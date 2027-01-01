import importlib
import importlib.util
import io
import json
import logging
import os
import re
import shutil
import subprocess
import tempfile
from dataclasses import dataclass, field
from html.parser import HTMLParser
from pathlib import Path
from typing import Any, Callable, Dict, Iterable, List, Optional, Tuple

logger = logging.getLogger(__name__)

SCHEMA_VERSION = 1

MODALITY_DOCUMENT = "DOCUMENT"
MODALITY_IMAGE = "IMAGE"
MODALITY_AUDIO = "AUDIO"
MODALITY_VIDEO = "VIDEO"

DEFAULT_VIDEO_KEYFRAME_INTERVAL_SECONDS = 10
PROCESSOR_FIELD_LIMIT = 64
FFMPEG_VERSION_LIMIT = 64
COMMAND_DETAIL_LIMIT = 500
COMMAND_TIMEOUT_SECONDS = 600
MAX_VIDEO_KEYFRAMES = 300
MAX_TEXT_PARSE_BYTES = 64 * 1024 * 1024
MAX_PDF_PAGES = 500
_RAPIDOCR_ENGINE: Any = None


class ParserError(Exception):
    pass


class UnsupportedFormatError(ParserError):
    pass


@dataclass
class ParseContext:
    filename: str = ""
    extension: str = ""
    mime_type: str = ""
    modality: str = ""
    ocr_enabled: bool = True
    video_keyframe_interval_seconds: int = DEFAULT_VIDEO_KEYFRAME_INTERVAL_SECONDS
    work_dir: Optional[Path] = None


@dataclass
class AudioArtifact:
    path: Path
    format: str = "wav"
    processor: str = "ffmpeg"
    processor_version: str = "1.0"
    metadata: Dict[str, Any] = field(default_factory=dict)


@dataclass
class ParseResult:
    ir: Dict[str, Any]
    processor: str
    processor_version: str = "1.0"
    metadata: Dict[str, Any] = field(default_factory=dict)
    audio: Optional[AudioArtifact] = None


@dataclass(frozen=True)
class RegisteredParser:
    name: str
    modality: str
    parse: Callable[[Path, ParseContext], ParseResult]


EXTENSION_PARSERS: Dict[str, RegisteredParser] = {}
MIME_PARSERS: Dict[str, RegisteredParser] = {}


def normalize_extension(extension: str) -> str:
    return str(extension or "").strip().lower().lstrip(".")


def normalize_mime_type(mime_type: str) -> str:
    return str(mime_type or "").split(";", 1)[0].strip().lower()


def register_parser(
    name: str,
    modality: str,
    extensions: Iterable[str],
    mime_types: Iterable[str] = (),
) -> Callable[[Callable[[Path, ParseContext], ParseResult]], Callable[[Path, ParseContext], ParseResult]]:
    def decorator(function: Callable[[Path, ParseContext], ParseResult]) -> Callable[[Path, ParseContext], ParseResult]:
        spec = RegisteredParser(name=name, modality=modality, parse=function)
        for extension in extensions:
            EXTENSION_PARSERS[normalize_extension(extension)] = spec
        for mime_type in mime_types:
            MIME_PARSERS[normalize_mime_type(mime_type)] = spec
        return function

    return decorator


def get_parser(extension: str = "", mime_type: str = "") -> RegisteredParser:
    normalized_extension = normalize_extension(extension)
    if normalized_extension in EXTENSION_PARSERS:
        return EXTENSION_PARSERS[normalized_extension]
    normalized_mime = normalize_mime_type(mime_type)
    if normalized_mime in MIME_PARSERS:
        return MIME_PARSERS[normalized_mime]
    detail = normalized_extension or normalized_mime or "(unknown)"
    raise UnsupportedFormatError("不支持的文件格式: %s" % detail)


def select_parser(extension: str = "", mime_type: str = "") -> RegisteredParser:
    return get_parser(extension, mime_type)


def parse_file(path: Path, context: Optional[ParseContext] = None) -> ParseResult:
    file_path = Path(path)
    if not file_path.is_file():
        raise ParserError("输入文件不存在: %s" % file_path)
    if context is None:
        context = ParseContext(
            filename=file_path.name,
            extension=normalize_extension(file_path.suffix),
        )
    extension = context.extension or normalize_extension(
        Path(context.filename or file_path.name).suffix
    )
    spec = get_parser(extension, context.mime_type)
    return spec.parse(file_path, context)


def make_locator(
    page_no: Optional[int] = None,
    time_from_ms: Optional[int] = None,
    time_to_ms: Optional[int] = None,
    bbox: Optional[List[float]] = None,
    frame_index: Optional[int] = None,
) -> Optional[Dict[str, Any]]:
    locator = {
        "pageNo": page_no,
        "timeFromMs": time_from_ms,
        "timeToMs": time_to_ms,
        "bbox": bbox,
        "frameIndex": frame_index,
    }
    if all(value is None for value in locator.values()):
        return None
    return locator


def make_segment(
    segment_type: str,
    text: str,
    markdown: Optional[str] = None,
    locator: Optional[Dict[str, Any]] = None,
    metadata: Optional[Dict[str, Any]] = None,
) -> Dict[str, Any]:
    return {
        "type": segment_type,
        "text": text,
        "markdown": markdown,
        "locator": locator,
        "metadata": metadata if metadata is not None else {},
    }


def make_ir(
    modality: str,
    segments: List[Dict[str, Any]],
    metadata: Optional[Dict[str, Any]] = None,
) -> Dict[str, Any]:
    return {
        "schemaVersion": SCHEMA_VERSION,
        "modality": modality,
        "metadata": metadata if metadata is not None else {},
        "segments": list(segments),
    }


def _truncate_field(value: Any, limit: int = PROCESSOR_FIELD_LIMIT) -> str:
    text = str(value or "").strip()
    return text[:limit]


def _module_version(module_name: str, default: str = "1.0") -> str:
    try:
        module = importlib.import_module(module_name)
    except Exception:
        return default
    version = getattr(module, "__version__", None)
    return _truncate_field(version) if version else default


def _import_optional(module_name: str, package_name: str, purpose: str) -> Any:
    try:
        return importlib.import_module(module_name)
    except ImportError as exc:
        raise ParserError("%s需要安装 %s" % (purpose, package_name)) from exc


def _ocr_engine_name() -> str:
    configured = str(os.environ.get("MULTIMODAL_OCR_ENGINE") or "auto").strip().lower()
    if configured in ("tesseract", "pytesseract"):
        return "tesseract"
    if configured in ("rapidocr", "rapid-ocr"):
        return "rapidocr"
    if configured not in ("", "auto"):
        raise ParserError("不支持的 OCR 引擎配置: %s" % configured)
    if importlib.util.find_spec("rapidocr") is not None:
        return "rapidocr"
    return "tesseract"


def _rapidocr_engine() -> Any:
    global _RAPIDOCR_ENGINE
    if _RAPIDOCR_ENGINE is None:
        module = _import_optional("rapidocr", "rapidocr", "RapidOCR ")
        engine_class = getattr(module, "RapidOCR", None)
        if engine_class is None:
            raise ParserError("RapidOCR 版本不兼容，缺少 RapidOCR 类")
        try:
            _RAPIDOCR_ENGINE = engine_class()
        except Exception as exc:
            raise ParserError("RapidOCR 初始化失败: %s" % exc) from exc
    return _RAPIDOCR_ENGINE


def _rapidocr_text(source: Any, purpose: str) -> str:
    if hasattr(source, "convert"):
        try:
            import numpy as np

            source = np.asarray(source.convert("RGB"))
        except Exception as exc:
            raise ParserError("%s失败: %s" % (purpose, exc)) from exc
    try:
        result = _rapidocr_engine()(source)
    except ParserError:
        raise
    except Exception as exc:
        raise ParserError("%s失败: %s" % (purpose, exc)) from exc
    texts = getattr(result, "txts", None) or []
    return "\n".join(str(item).strip() for item in texts if str(item).strip())


def _ocr_image_text(source: Any, tesseract_image: Any, purpose: str) -> Tuple[str, str]:
    if _ocr_engine_name() == "rapidocr":
        return _rapidocr_text(source, purpose), "rapidocr"
    pytesseract = _import_optional("pytesseract", "pytesseract", purpose)
    try:
        text = (pytesseract.image_to_string(tesseract_image) or "").strip()
    except Exception as exc:
        raise ParserError("%s失败: %s" % (purpose, exc)) from exc
    return text, "tesseract"


def _table_to_markdown(rows: List[List[str]]) -> str:
    normalized = [row for row in rows if any(cell for cell in row)]
    if not normalized:
        return ""
    width = max(len(row) for row in normalized)
    padded = [row + [""] * (width - len(row)) for row in normalized]

    def escape(cell: str) -> str:
        return cell.replace("|", "\\|").replace("\n", " ").strip()

    lines = [
        "| " + " | ".join(escape(cell) for cell in padded[0]) + " |",
        "| " + " | ".join("---" for _ in range(width)) + " |",
    ]
    for row in padded[1:]:
        lines.append("| " + " | ".join(escape(cell) for cell in row) + " |")
    return "\n".join(lines)


_BLOCK_TAGS = {
    "address",
    "article",
    "aside",
    "blockquote",
    "br",
    "dd",
    "div",
    "dl",
    "dt",
    "figcaption",
    "figure",
    "footer",
    "form",
    "h1",
    "h2",
    "h3",
    "h4",
    "h5",
    "h6",
    "header",
    "hr",
    "li",
    "main",
    "nav",
    "ol",
    "p",
    "pre",
    "section",
    "table",
    "td",
    "th",
    "tr",
    "ul",
}


class _HTMLTextExtractor(HTMLParser):
    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.parts: List[str] = []
        self._skip_depth = 0

    def handle_starttag(self, tag: str, attrs: Any) -> None:
        normalized = tag.lower()
        if normalized in ("script", "style"):
            self._skip_depth += 1
        elif normalized in _BLOCK_TAGS:
            self.parts.append("\n")

    def handle_startendtag(self, tag: str, attrs: Any) -> None:
        if tag.lower() in _BLOCK_TAGS:
            self.parts.append("\n")

    def handle_endtag(self, tag: str) -> None:
        normalized = tag.lower()
        if normalized in ("script", "style"):
            if self._skip_depth > 0:
                self._skip_depth -= 1
        elif normalized in _BLOCK_TAGS:
            self.parts.append("\n")

    def handle_data(self, data: str) -> None:
        if self._skip_depth == 0:
            self.parts.append(data)


@register_parser(
    "text",
    MODALITY_DOCUMENT,
    extensions=("txt", "md", "markdown", "csv", "json", "xml", "log"),
    mime_types=(
        "text/plain",
        "text/markdown",
        "text/csv",
        "application/json",
        "application/xml",
        "text/xml",
    ),
)
def parse_text(path: Path, context: ParseContext) -> ParseResult:
    if Path(path).stat().st_size > MAX_TEXT_PARSE_BYTES:
        raise ParserError("文本文件超过解析大小限制（64 MB）")
    raw = Path(path).read_bytes()
    text = raw.decode("utf-8", errors="replace").lstrip("\ufeff").strip()
    if not text:
        raise ParserError("文本文件内容为空: %s" % (context.filename or Path(path).name))
    metadata = {"charCount": len(text)}
    ir = make_ir(MODALITY_DOCUMENT, [make_segment("TEXT", text)], metadata)
    return ParseResult(ir=ir, processor="text", processor_version="1.0", metadata=metadata)


@register_parser(
    "html",
    MODALITY_DOCUMENT,
    extensions=("html", "htm"),
    mime_types=("text/html", "application/xhtml+xml"),
)
def parse_html(path: Path, context: ParseContext) -> ParseResult:
    if Path(path).stat().st_size > MAX_TEXT_PARSE_BYTES:
        raise ParserError("HTML 文件超过解析大小限制（64 MB）")
    raw = Path(path).read_bytes()
    source = raw.decode("utf-8", errors="replace").lstrip("\ufeff")
    extractor = _HTMLTextExtractor()
    try:
        extractor.feed(source)
        extractor.close()
    except Exception as exc:
        raise ParserError("HTML 解析失败: %s" % exc) from exc
    combined = "".join(extractor.parts)
    lines: List[str] = []
    for line in combined.splitlines():
        cleaned = re.sub(r"[ \t\r\f\v]+", " ", line).strip()
        if cleaned:
            lines.append(cleaned)
    text = "\n".join(lines).strip()
    if not text:
        raise ParserError("HTML 未提取到文本: %s" % (context.filename or Path(path).name))
    metadata = {"charCount": len(text)}
    ir = make_ir(MODALITY_DOCUMENT, [make_segment("TEXT", text)], metadata)
    return ParseResult(ir=ir, processor="html", processor_version="1.0", metadata=metadata)


def _import_pymupdf() -> Any:
    try:
        return importlib.import_module("fitz")
    except ImportError:
        pass
    try:
        return importlib.import_module("pymupdf")
    except ImportError as exc:
        raise ParserError("PDF 解析需要安装 PyMuPDF (pymupdf)") from exc


def _pymupdf_version(module: Any) -> str:
    for attribute in ("__version__", "VersionBind"):
        value = getattr(module, attribute, None)
        if value:
            return _truncate_field(value)
    return "1.0"


def _ocr_pdf_page(page: Any, page_no: int) -> str:
    image_module = _import_optional("PIL.Image", "pillow", "PDF OCR ")
    try:
        pixmap = page.get_pixmap(dpi=200)
        image_bytes = pixmap.tobytes("png")
    except Exception as exc:
        raise ParserError("PDF 第 %s 页渲染失败: %s" % (page_no, exc)) from exc
    with image_module.open(io.BytesIO(image_bytes)) as image:
        text, _ = _ocr_image_text(image, image, "PDF 第 %s 页 OCR " % page_no)
        return text


@register_parser(
    "pdf",
    MODALITY_DOCUMENT,
    extensions=("pdf",),
    mime_types=("application/pdf",),
)
def parse_pdf(path: Path, context: ParseContext) -> ParseResult:
    fitz = _import_pymupdf()
    try:
        document = fitz.open(str(path))
    except Exception as exc:
        raise ParserError("PDF 打开失败: %s" % exc) from exc
    try:
        segments: List[Dict[str, Any]] = []
        page_count = int(getattr(document, "page_count", 0) or 0)
        if page_count > MAX_PDF_PAGES:
            raise ParserError("PDF 页数超过解析上限（%s 页）" % MAX_PDF_PAGES)
        ocr_pages = 0
        for page_index in range(page_count):
            page_no = page_index + 1
            page = document.load_page(page_index)
            text = (page.get_text("text") or "").strip()
            if text:
                segments.append(
                    make_segment("TEXT", text, locator=make_locator(page_no=page_no))
                )
                continue
            if not context.ocr_enabled:
                continue
            ocr_text = _ocr_pdf_page(page, page_no)
            if ocr_text:
                ocr_pages += 1
                segments.append(
                    make_segment(
                        "TEXT",
                        ocr_text,
                        locator=make_locator(page_no=page_no),
                        metadata={"source": "ocr"},
                    )
                )
        if not segments:
            if context.ocr_enabled:
                raise ParserError(
                    "PDF 未提取到文本: OCR 未提取到文本 (%s)" % (context.filename or Path(path).name)
                )
            raise ParserError("PDF 未提取到文本且未启用 OCR: %s" % (context.filename or Path(path).name))
        metadata = {"pages": page_count, "ocrPages": ocr_pages}
        ir = make_ir(MODALITY_DOCUMENT, segments, metadata)
        return ParseResult(
            ir=ir,
            processor="pymupdf",
            processor_version=_pymupdf_version(fitz),
            metadata=metadata,
        )
    finally:
        try:
            document.close()
        except Exception:
            pass


@register_parser(
    "docx",
    MODALITY_DOCUMENT,
    extensions=("docx",),
    mime_types=("application/vnd.openxmlformats-officedocument.wordprocessingml.document",),
)
def parse_docx(path: Path, context: ParseContext) -> ParseResult:
    docx_module = _import_optional("docx", "python-docx", "DOCX 解析")
    try:
        document = docx_module.Document(str(path))
    except Exception as exc:
        raise ParserError("DOCX 打开失败: %s" % exc) from exc
    from docx.table import Table
    from docx.text.paragraph import Paragraph

    segments: List[Dict[str, Any]] = []
    paragraph_count = 0
    table_count = 0
    for child in document.element.body.iterchildren():
        tag = child.tag.rsplit("}", 1)[-1]
        if tag == "p":
            text = (Paragraph(child, document).text or "").strip()
            if text:
                paragraph_count += 1
                segments.append(make_segment("TEXT", text))
        elif tag == "tbl":
            table = Table(child, document)
            rows = [[(cell.text or "").strip() for cell in row.cells] for row in table.rows]
            markdown = _table_to_markdown(rows)
            if markdown:
                table_count += 1
                segments.append(make_segment("TABLE", markdown, markdown=markdown))
    if not segments:
        raise ParserError("DOCX 未提取到文本: %s" % (context.filename or Path(path).name))
    metadata = {"paragraphs": paragraph_count, "tables": table_count}
    ir = make_ir(MODALITY_DOCUMENT, segments, metadata)
    return ParseResult(
        ir=ir,
        processor="python-docx",
        processor_version=_module_version("docx"),
        metadata=metadata,
    )


@register_parser(
    "pptx",
    MODALITY_DOCUMENT,
    extensions=("pptx",),
    mime_types=("application/vnd.openxmlformats-officedocument.presentationml.presentation",),
)
def parse_pptx(path: Path, context: ParseContext) -> ParseResult:
    pptx_module = _import_optional("pptx", "python-pptx", "PPTX 解析")
    try:
        presentation = pptx_module.Presentation(str(path))
    except Exception as exc:
        raise ParserError("PPTX 打开失败: %s" % exc) from exc
    segments: List[Dict[str, Any]] = []
    slide_count = 0
    for slide_index, slide in enumerate(presentation.slides, start=1):
        slide_count += 1
        parts: List[str] = []
        for shape in slide.shapes:
            if getattr(shape, "has_text_frame", False):
                text = (shape.text_frame.text or "").strip()
                if text:
                    parts.append(text)
            elif getattr(shape, "has_table", False):
                rows = [[(cell.text or "").strip() for cell in row.cells] for row in shape.table.rows]
                markdown = _table_to_markdown(rows)
                if markdown:
                    parts.append(markdown)
        text = "\n".join(part for part in parts if part).strip()
        if text:
            segments.append(
                make_segment("TEXT", text, locator=make_locator(page_no=slide_index))
            )
    if not segments:
        raise ParserError("PPTX 未提取到文本: %s" % (context.filename or Path(path).name))
    metadata = {"pages": slide_count}
    ir = make_ir(MODALITY_DOCUMENT, segments, metadata)
    return ParseResult(
        ir=ir,
        processor="python-pptx",
        processor_version=_module_version("pptx"),
        metadata=metadata,
    )


@register_parser(
    "xlsx",
    MODALITY_DOCUMENT,
    extensions=("xlsx",),
    mime_types=("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",),
)
def parse_xlsx(path: Path, context: ParseContext) -> ParseResult:
    openpyxl_module = _import_optional("openpyxl", "openpyxl", "XLSX 解析")
    try:
        workbook = openpyxl_module.load_workbook(
            filename=str(path), read_only=True, data_only=True
        )
    except Exception as exc:
        raise ParserError("XLSX 打开失败: %s" % exc) from exc
    try:
        segments: List[Dict[str, Any]] = []
        sheet_count = 0
        for sheet_index, sheet in enumerate(workbook.worksheets, start=1):
            sheet_count += 1
            lines: List[str] = []
            for row in sheet.iter_rows(values_only=True):
                cells: List[str] = []
                for value in row:
                    if value is None:
                        continue
                    text = str(value).strip()
                    if text:
                        cells.append(text)
                if cells:
                    lines.append(" | ".join(cells))
            if lines:
                segments.append(
                    make_segment(
                        "TEXT",
                        "\n".join(lines),
                        locator=make_locator(page_no=sheet_index),
                        metadata={"sheet": sheet.title},
                    )
                )
        if not segments:
            raise ParserError("XLSX 未提取到文本: %s" % (context.filename or Path(path).name))
        metadata = {"pages": sheet_count, "sheets": sheet_count}
        ir = make_ir(MODALITY_DOCUMENT, segments, metadata)
        return ParseResult(
            ir=ir,
            processor="openpyxl",
            processor_version=_module_version("openpyxl"),
            metadata=metadata,
        )
    finally:
        workbook.close()


@register_parser(
    "image",
    MODALITY_IMAGE,
    extensions=("png", "jpg", "jpeg", "gif", "bmp", "tif", "tiff", "webp"),
    mime_types=(
        "image/png",
        "image/jpeg",
        "image/gif",
        "image/bmp",
        "image/tiff",
        "image/webp",
    ),
)
def parse_image(path: Path, context: ParseContext) -> ParseResult:
    image_module = _import_optional("PIL.Image", "pillow", "图片解析")
    filename = context.filename or Path(path).name
    with image_module.open(str(path)) as image:
        width, height = image.size
        if context.ocr_enabled:
            text, ocr_engine = _ocr_image_text(path, image, "图片 OCR ")
            if not text:
                raise ParserError("OCR 未提取到文本: %s" % filename)
            processor = "pillow+" + ocr_engine
        else:
            text = "IMAGE: %s" % filename
            processor = "pillow"
    metadata = {"width": width, "height": height, "ocrEnabled": bool(context.ocr_enabled)}
    segments = [
        make_segment(
            "IMAGE",
            text,
            metadata={"width": width, "height": height},
        )
    ]
    ir = make_ir(MODALITY_IMAGE, segments, metadata)
    return ParseResult(
        ir=ir,
        processor=processor,
        processor_version=_module_version("PIL"),
        metadata=metadata,
    )


def _require_ffmpeg_tools() -> None:
    if shutil.which("ffmpeg") is None:
        raise ParserError("音视频解析需要 ffmpeg，但当前环境未找到 ffmpeg")
    if shutil.which("ffprobe") is None:
        raise ParserError("音视频解析需要 ffprobe，但当前环境未找到 ffprobe")


def _run_command(args: List[str], action: str) -> Tuple[str, str]:
    command = list(args)
    if command and not os.path.isabs(command[0]):
        resolved = shutil.which(command[0])
        if resolved:
            command[0] = resolved
    try:
        completed = subprocess.run(
            command,
            stdin=subprocess.DEVNULL,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            check=False,
            timeout=COMMAND_TIMEOUT_SECONDS,
        )
    except subprocess.TimeoutExpired as exc:
        raise ParserError("%s: 命令执行超时（%ss）" % (action, COMMAND_TIMEOUT_SECONDS)) from exc
    except OSError as exc:
        raise ParserError("%s: %s" % (action, exc)) from exc
    stdout = completed.stdout.decode("utf-8", errors="replace") if completed.stdout else ""
    stderr = completed.stderr.decode("utf-8", errors="replace") if completed.stderr else ""
    if completed.returncode != 0:
        detail = (stderr or stdout).strip()
        if len(detail) > COMMAND_DETAIL_LIMIT:
            detail = detail[:COMMAND_DETAIL_LIMIT]
        raise ParserError("%s（退出码 %s）: %s" % (action, completed.returncode, detail))
    return stdout, stderr


def _ffmpeg_version() -> str:
    stdout, stderr = _run_command(["ffmpeg", "-version"], "ffmpeg 版本检测失败")
    text = (stdout or stderr).strip()
    first_line = text.splitlines()[0].strip() if text else "ffmpeg"
    return _truncate_field(first_line, FFMPEG_VERSION_LIMIT)


def _ffprobe_duration_ms(path: Path) -> int:
    stdout, _ = _run_command(
        [
            "ffprobe",
            "-v",
            "error",
            "-show_entries",
            "format=duration",
            "-of",
            "json",
            str(path),
        ],
        "ffprobe 读取媒体时长失败",
    )
    try:
        payload = json.loads(stdout or "{}")
    except ValueError as exc:
        raise ParserError("ffprobe 输出解析失败: %s" % exc) from exc
    format_info = payload.get("format") or {}
    try:
        seconds = float(format_info.get("duration"))
    except (TypeError, ValueError):
        seconds = 0.0
    if seconds < 0:
        seconds = 0.0
    return int(round(seconds * 1000))


def _extract_wav(input_path: Path, output_path: Path, drop_video: bool) -> None:
    command = ["ffmpeg", "-y", "-i", str(input_path)]
    if drop_video:
        command.append("-vn")
    command.extend(["-ac", "1", "-ar", "16000", "-f", "wav", str(output_path)])
    _run_command(command, "ffmpeg 抽取音频失败")
    if not output_path.is_file():
        raise ParserError("ffmpeg 未生成音频文件: %s" % output_path.name)


def _resolve_work_dir(context: ParseContext, path: Path) -> Path:
    work_dir = Path(context.work_dir) if context.work_dir is not None else Path(path).parent
    work_dir.mkdir(parents=True, exist_ok=True)
    return work_dir


@register_parser(
    "audio",
    MODALITY_AUDIO,
    extensions=("mp3", "wav", "m4a", "flac", "ogg", "aac"),
    mime_types=(
        "audio/mpeg",
        "audio/wav",
        "audio/x-wav",
        "audio/mp4",
        "audio/flac",
        "audio/ogg",
        "audio/aac",
    ),
)
def parse_audio(path: Path, context: ParseContext) -> ParseResult:
    _require_ffmpeg_tools()
    duration_ms = _ffprobe_duration_ms(path)
    work_dir = _resolve_work_dir(context, path)
    wav_path = work_dir / "audio.wav"
    _extract_wav(path, wav_path, drop_video=False)
    version = _ffmpeg_version()
    metadata = {"durationMs": duration_ms}
    audio = AudioArtifact(
        path=wav_path,
        format="wav",
        processor="ffmpeg",
        processor_version=version,
        metadata=dict(metadata),
    )
    ir = make_ir(MODALITY_AUDIO, [], metadata)
    return ParseResult(
        ir=ir,
        processor="ffmpeg",
        processor_version=version,
        metadata=metadata,
        audio=audio,
    )


def _video_ocr_modules() -> Optional[Tuple[Any, Any]]:
    try:
        image_module = importlib.import_module("PIL.Image")
        pytesseract = importlib.import_module("pytesseract")
    except ImportError:
        return None
    try:
        pytesseract.get_tesseract_version()
    except Exception:
        return None
    return image_module, pytesseract


@register_parser(
    "video",
    MODALITY_VIDEO,
    extensions=("mp4", "mov", "mkv", "webm", "avi"),
    mime_types=(
        "video/mp4",
        "video/quicktime",
        "video/x-matroska",
        "video/webm",
        "video/x-msvideo",
    ),
)
def parse_video(path: Path, context: ParseContext) -> ParseResult:
    _require_ffmpeg_tools()
    duration_ms = _ffprobe_duration_ms(path)
    work_dir = _resolve_work_dir(context, path)
    wav_path = work_dir / "audio.wav"
    has_audio = True
    try:
        _extract_wav(path, wav_path, drop_video=True)
    except ParserError:
        has_audio = False
        if wav_path.exists():
            wav_path.unlink()
    try:
        interval = int(context.video_keyframe_interval_seconds)
    except (TypeError, ValueError):
        interval = DEFAULT_VIDEO_KEYFRAME_INTERVAL_SECONDS
    if interval <= 0:
        interval = DEFAULT_VIDEO_KEYFRAME_INTERVAL_SECONDS
    segments: List[Dict[str, Any]] = []
    with tempfile.TemporaryDirectory(prefix="frames-", dir=str(work_dir)) as frames_dir_name:
        frames_dir = Path(frames_dir_name)
        _run_command(
            [
                "ffmpeg",
                "-y",
                "-i",
                str(path),
                "-vf",
                "fps=1/%s" % interval,
                "-frames:v", str(MAX_VIDEO_KEYFRAMES),
                str(frames_dir / "frame-%06d.png"),
            ],
            "ffmpeg 抽取视频关键帧失败",
        )
        frames = sorted(frames_dir.glob("frame-*.png"))
        if context.ocr_enabled:
            if _ocr_engine_name() == "rapidocr":
                for index, frame_path in enumerate(frames):
                    try:
                        text = _rapidocr_text(str(frame_path), "视频关键帧 OCR ")
                    except Exception as exc:
                        logger.warning("视频关键帧 OCR 失败 %s: %s", frame_path.name, exc)
                        continue
                    if not text:
                        continue
                    segments.append(
                        make_segment(
                            "VIDEO_FRAME",
                            text,
                            locator=make_locator(
                                time_from_ms=index * interval * 1000,
                                time_to_ms=(index + 1) * interval * 1000,
                                frame_index=index,
                            ),
                            metadata={"frameIndex": index},
                        )
                    )
            else:
                modules = _video_ocr_modules()
                if modules is None:
                    logger.warning("视频 OCR 依赖不可用，跳过关键帧 OCR")
                else:
                    image_module, pytesseract = modules
                    for index, frame_path in enumerate(frames):
                        try:
                            with image_module.open(str(frame_path)) as image:
                                text = (pytesseract.image_to_string(image) or "").strip()
                        except Exception as exc:
                            logger.warning("视频关键帧 OCR 失败 %s: %s", frame_path.name, exc)
                            continue
                        if not text:
                            continue
                        segments.append(
                            make_segment(
                                "VIDEO_FRAME",
                                text,
                                locator=make_locator(
                                    time_from_ms=index * interval * 1000,
                                    time_to_ms=(index + 1) * interval * 1000,
                                    frame_index=index,
                                ),
                                metadata={"frameIndex": index},
                            )
                        )
    version = _ffmpeg_version()
    metadata = {
        "durationMs": duration_ms,
        "keyframeIntervalSeconds": interval,
        "keyframes": len(frames),
        "ocrKeyframes": len(segments),
        "hasAudio": has_audio,
    }
    audio = None
    if has_audio:
        audio = AudioArtifact(
            path=wav_path,
            format="wav",
            processor="ffmpeg",
            processor_version=version,
            metadata={"durationMs": duration_ms},
        )
    ir = make_ir(MODALITY_VIDEO, segments, metadata)
    return ParseResult(
        ir=ir,
        processor="ffmpeg",
        processor_version=version,
        metadata=metadata,
        audio=audio,
    )
