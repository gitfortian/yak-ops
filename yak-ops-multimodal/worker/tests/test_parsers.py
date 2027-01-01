import importlib
import importlib.util
import json
import os
import tempfile
import unittest
from pathlib import Path
from unittest import mock

from yak_ops_mm_worker import parsers
from yak_ops_mm_worker.parsers import (
    ParseContext,
    ParserError,
    UnsupportedFormatError,
    get_parser,
    parse_file,
    select_parser,
)


def module_available(name):
    return importlib.util.find_spec(name) is not None


HAS_DOCX = module_available("docx")
HAS_OPENPYXL = module_available("openpyxl")
HAS_PIL = module_available("PIL")
HAS_PPTX = module_available("pptx")
HAS_PYMUPDF = module_available("fitz") or module_available("pymupdf")


class ParserTestBase(unittest.TestCase):
    def setUp(self):
        self._temp = tempfile.TemporaryDirectory()
        self.addCleanup(self._temp.cleanup)
        self.temp_dir = Path(self._temp.name)

    def write(self, name, content):
        path = self.temp_dir / name
        if isinstance(content, bytes):
            path.write_bytes(content)
        else:
            path.write_text(content, encoding="utf-8")
        return path

    def assert_ir_schema(self, ir, modality=None):
        self.assertEqual(ir["schemaVersion"], 1)
        self.assertIn(ir["modality"], ("DOCUMENT", "IMAGE", "AUDIO", "VIDEO"))
        if modality is not None:
            self.assertEqual(ir["modality"], modality)
        self.assertIsInstance(ir["metadata"], dict)
        self.assertIsInstance(ir["segments"], list)
        for segment in ir["segments"]:
            for key in ("type", "text", "markdown", "locator", "metadata"):
                self.assertIn(key, segment)
            self.assertIn(segment["type"], ("TEXT", "TABLE", "IMAGE", "AUDIO", "VIDEO_FRAME"))
            self.assertIsInstance(segment["text"], str)
            self.assertIsInstance(segment["metadata"], dict)
            locator = segment["locator"]
            if locator is not None:
                self.assertIsInstance(locator, dict)
                self.assertTrue(
                    set(locator).issubset(
                        {"pageNo", "timeFromMs", "timeToMs", "bbox", "frameIndex"}
                    )
                )
        json.dumps(ir, ensure_ascii=False)


class TextParserTest(ParserTestBase):
    def test_text_and_markdown_parsing(self):
        for extension in ("txt", "md", "markdown", "csv", "json", "xml", "log"):
            path = self.write("sample.%s" % extension, "多模态 content\nsecond line")
            result = parse_file(path)
            self.assert_ir_schema(result.ir, "DOCUMENT")
            self.assertEqual(len(result.ir["segments"]), 1)
            segment = result.ir["segments"][0]
            self.assertEqual(segment["type"], "TEXT")
            self.assertIn("多模态 content", segment["text"])
            self.assertEqual(segment["locator"], None)
            self.assertTrue(result.processor)
            self.assertTrue(result.processor_version)
            self.assertEqual(result.metadata["charCount"], len(segment["text"]))

    def test_utf8_replacement_does_not_fail(self):
        path = self.write("broken.txt", b"hello \xff world")
        result = parse_file(path)
        self.assert_ir_schema(result.ir, "DOCUMENT")
        self.assertIn("hello", result.ir["segments"][0]["text"])

    def test_html_parsing(self):
        html = (
            "<html><head><title>Title &amp; More</title>"
            "<style>.hidden { color: red; }</style>"
            "<script>window.secret = 'hidden';</script></head>"
            "<body><h1>Heading</h1><p>Hello <b>world</b></p>"
            "<div>Second &lt;block&gt;</div></body></html>"
        )
        path = self.write("page.html", html)
        result = parse_file(path)
        self.assert_ir_schema(result.ir, "DOCUMENT")
        text = result.ir["segments"][0]["text"]
        self.assertIn("Heading", text)
        self.assertIn("Hello world", text)
        self.assertIn("Second <block>", text)
        self.assertNotIn("hidden", text)
        self.assertNotIn("color: red", text)
        self.assertNotIn("<h1>", text)

    def test_html_without_text_fails(self):
        path = self.write("empty.html", "<html><script>var x = 1;</script></html>")
        with self.assertRaises(ParserError):
            parse_file(path)


class OcrEngineSelectionTest(unittest.TestCase):
    def test_ocr_engine_env_selection(self):
        with mock.patch.dict(os.environ, {"MULTIMODAL_OCR_ENGINE": "tesseract"}):
            self.assertEqual(parsers._ocr_engine_name(), "tesseract")
        with mock.patch.dict(os.environ, {"MULTIMODAL_OCR_ENGINE": "rapidocr"}):
            self.assertEqual(parsers._ocr_engine_name(), "rapidocr")
        with mock.patch.dict(os.environ, {"MULTIMODAL_OCR_ENGINE": "unknown"}):
            with self.assertRaises(ParserError):
                parsers._ocr_engine_name()


class RegistryTest(ParserTestBase):
    def test_parser_selection_by_extension_and_mime(self):
        self.assertIs(get_parser("TXT", "").parse, parsers.parse_text)
        self.assertIs(get_parser(".md").parse, parsers.parse_text)
        self.assertIs(get_parser("html").parse, parsers.parse_html)
        self.assertIs(get_parser("", "text/html; charset=utf-8").parse, parsers.parse_html)
        self.assertIs(select_parser("pdf").parse, parsers.parse_pdf)
        self.assertIs(get_parser("", "image/png").parse, parsers.parse_image)
        self.assertIs(get_parser("", "audio/mpeg").parse, parsers.parse_audio)
        self.assertIs(get_parser("", "video/mp4").parse, parsers.parse_video)

    def test_unsupported_format(self):
        with self.assertRaises(UnsupportedFormatError) as context:
            get_parser("exe")
        self.assertIn("exe", str(context.exception))
        path = self.write("archive.bin", b"\x00\x01\x02")
        with self.assertRaises(UnsupportedFormatError):
            parse_file(path)

    def test_audio_and_video_require_ffmpeg_tools(self):
        audio_path = self.write("audio.mp3", b"not-real-audio")
        video_path = self.write("video.mp4", b"not-real-video")
        with mock.patch.object(parsers.shutil, "which", return_value=None):
            with self.assertRaises(ParserError) as context:
                parse_file(audio_path)
            self.assertIn("ffmpeg", str(context.exception))
        with mock.patch.object(
            parsers.shutil,
            "which",
            side_effect=lambda name: "/usr/bin/ffmpeg" if name == "ffmpeg" else None,
        ):
            with self.assertRaises(ParserError) as context:
                parse_file(video_path)
            self.assertIn("ffprobe", str(context.exception))

    def test_audio_parsing_with_mocked_ffmpeg(self):
        audio_path = self.write("audio.mp3", b"fake-mpeg")
        output_wav = self.temp_dir / "audio.wav"

        def fake_run_command(args, action):
            if args[0] == "ffprobe":
                return json.dumps({"format": {"duration": "1.5"}}), ""
            if args[0] == "ffmpeg" and "-version" in args:
                return "ffmpeg version 6.1.1 Copyright (c) 2000-2023 the FFmpeg developers", ""
            if args[0] == "ffmpeg":
                Path(args[-1]).write_bytes(b"RIFF-fake-wav")
                return "", ""
            raise AssertionError("unexpected command: %s" % args)

        context = ParseContext(
            filename="audio.mp3",
            extension="mp3",
            modality="AUDIO",
            work_dir=self.temp_dir,
        )
        with mock.patch.object(parsers, "_require_ffmpeg_tools", return_value=None):
            with mock.patch.object(parsers, "_run_command", side_effect=fake_run_command):
                result = parse_file(audio_path, context)
        self.assert_ir_schema(result.ir, "AUDIO")
        self.assertEqual(result.ir["segments"], [])
        self.assertEqual(result.ir["metadata"]["durationMs"], 1500)
        self.assertEqual(result.metadata["durationMs"], 1500)
        self.assertEqual(result.processor, "ffmpeg")
        self.assertLessEqual(len(result.processor_version), 64)
        self.assertTrue(result.processor_version.startswith("ffmpeg version"))
        self.assertIsNotNone(result.audio)
        self.assertEqual(result.audio.path, output_wav)
        self.assertEqual(result.audio.format, "wav")

    def test_video_parsing_with_mocked_ffmpeg_and_ocr(self):
        video_path = self.write("clip.mp4", b"fake-video")
        work_dir = self.temp_dir / "work"
        work_dir.mkdir()
        commands = []

        def fake_run_command(args, action):
            commands.append(list(args))
            if args[0] == "ffprobe":
                return json.dumps({"format": {"duration": "35.2"}}), ""
            if args[0] == "ffmpeg" and "-version" in args:
                return "ffmpeg version 6.1.1 Copyright (c) 2000-2023 the FFmpeg developers", ""
            if args[0] == "ffmpeg" and "-vf" in args:
                frames_dir = Path(args[-1]).parent
                for index in range(1, 4):
                    (frames_dir / ("frame-%06d.png" % index)).write_bytes(
                        b"frame-" + str(index).encode("ascii")
                    )
                return "", ""
            if args[0] == "ffmpeg":
                Path(args[-1]).write_bytes(b"RIFF-video-wav")
                return "", ""
            raise AssertionError("unexpected command: %s" % args)

        class FakeImageContext:
            def __enter__(self):
                return object()

            def __exit__(self, exc_type, exc, traceback):
                return False

        class FakeImageModule:
            @staticmethod
            def open(path):
                return FakeImageContext()

        class FakeTesseract:
            calls = 0

            @staticmethod
            def image_to_string(image):
                FakeTesseract.calls += 1
                return "frame text" if FakeTesseract.calls in (1, 3) else "   "

        context = ParseContext(
            filename="clip.mp4",
            extension="mp4",
            modality="VIDEO",
            ocr_enabled=True,
            video_keyframe_interval_seconds=10,
            work_dir=work_dir,
        )
        with mock.patch.object(parsers, "_require_ffmpeg_tools", return_value=None):
            with mock.patch.object(parsers, "_run_command", side_effect=fake_run_command):
                with mock.patch.object(
                    parsers,
                    "_video_ocr_modules",
                    return_value=(FakeImageModule, FakeTesseract),
                ):
                    result = parse_file(video_path, context)

        self.assert_ir_schema(result.ir, "VIDEO")
        self.assertEqual(len(result.ir["segments"]), 2)
        first, second = result.ir["segments"]
        self.assertEqual(first["type"], "VIDEO_FRAME")
        self.assertEqual(first["text"], "frame text")
        self.assertEqual(
            first["locator"],
            {
                "pageNo": None,
                "timeFromMs": 0,
                "timeToMs": 10000,
                "bbox": None,
                "frameIndex": 0,
            },
        )
        self.assertEqual(second["type"], "VIDEO_FRAME")
        self.assertEqual(second["locator"]["timeFromMs"], 20000)
        self.assertEqual(second["locator"]["timeToMs"], 30000)
        self.assertEqual(second["locator"]["frameIndex"], 2)
        self.assertEqual(result.metadata["durationMs"], 35200)
        self.assertEqual(result.metadata["keyframes"], 3)
        self.assertEqual(result.metadata["ocrKeyframes"], 2)
        self.assertEqual(result.metadata["keyframeIntervalSeconds"], 10)
        self.assertIsNotNone(result.audio)
        self.assertTrue(result.audio.path.is_file())
        wav_commands = [
            command
            for command in commands
            if command[0] == "ffmpeg" and "-f" in command and "wav" in command
        ]
        self.assertEqual(len(wav_commands), 1)
        self.assertIn("-vn", wav_commands[0])
        frame_commands = [
            command for command in commands if command[0] == "ffmpeg" and "-vf" in command
        ]
        self.assertEqual(len(frame_commands), 1)
        self.assertIn("fps=1/10", frame_commands[0])


class OptionalLibraryParserTest(ParserTestBase):
    @unittest.skipUnless(HAS_DOCX, "python-docx not installed")
    def test_docx_parsing(self):
        import docx

        document = docx.Document()
        document.add_paragraph("First paragraph")
        table = document.add_table(rows=2, cols=2)
        table.cell(0, 0).text = "Name"
        table.cell(0, 1).text = "Value"
        table.cell(1, 0).text = "Alpha"
        table.cell(1, 1).text = "Beta"
        document.add_paragraph("Last paragraph")
        path = self.temp_dir / "sample.docx"
        document.save(str(path))

        result = parse_file(path)
        self.assert_ir_schema(result.ir, "DOCUMENT")
        types = [segment["type"] for segment in result.ir["segments"]]
        self.assertEqual(types, ["TEXT", "TABLE", "TEXT"])
        self.assertIn("First paragraph", result.ir["segments"][0]["text"])
        self.assertIn("| Name | Value |", result.ir["segments"][1]["markdown"])
        self.assertIn("Last paragraph", result.ir["segments"][2]["text"])
        self.assertEqual(result.metadata["paragraphs"], 2)
        self.assertEqual(result.metadata["tables"], 1)

    @unittest.skipUnless(HAS_OPENPYXL, "openpyxl not installed")
    def test_xlsx_parsing(self):
        import openpyxl

        workbook = openpyxl.Workbook()
        sheet = workbook.active
        sheet.title = "Data"
        sheet.append(["Name", "Value"])
        sheet.append(["Alpha", 1])
        sheet2 = workbook.create_sheet("Empty")
        sheet2.append([None, None])
        path = self.temp_dir / "sample.xlsx"
        workbook.save(str(path))
        workbook.close()

        result = parse_file(path)
        self.assert_ir_schema(result.ir, "DOCUMENT")
        self.assertEqual(len(result.ir["segments"]), 1)
        segment = result.ir["segments"][0]
        self.assertEqual(segment["type"], "TEXT")
        self.assertIn("Name | Value", segment["text"])
        self.assertIn("Alpha | 1", segment["text"])
        self.assertEqual(segment["locator"]["pageNo"], 1)
        self.assertEqual(segment["metadata"]["sheet"], "Data")
        self.assertEqual(result.metadata["sheets"], 2)

    @unittest.skipUnless(HAS_PPTX, "python-pptx not installed")
    def test_pptx_parsing(self):
        from pptx import Presentation

        presentation = Presentation()
        slide = presentation.slides.add_slide(presentation.slide_layouts[0])
        slide.shapes.title.text = "Slide Title"
        path = self.temp_dir / "sample.pptx"
        presentation.save(str(path))

        result = parse_file(path)
        self.assert_ir_schema(result.ir, "DOCUMENT")
        self.assertEqual(len(result.ir["segments"]), 1)
        segment = result.ir["segments"][0]
        self.assertEqual(segment["type"], "TEXT")
        self.assertIn("Slide Title", segment["text"])
        self.assertEqual(segment["locator"]["pageNo"], 1)
        self.assertEqual(result.metadata["pages"], 1)

    @unittest.skipUnless(HAS_PYMUPDF, "PyMuPDF not installed")
    def test_pdf_parsing(self):
        if module_available("fitz"):
            fitz = importlib.import_module("fitz")
        else:
            fitz = importlib.import_module("pymupdf")
        document = fitz.open()
        page = document.new_page()
        page.insert_text((72, 72), "PDF page one content")
        path = self.temp_dir / "sample.pdf"
        path.write_bytes(document.tobytes())
        document.close()

        result = parse_file(path)
        self.assert_ir_schema(result.ir, "DOCUMENT")
        self.assertEqual(len(result.ir["segments"]), 1)
        segment = result.ir["segments"][0]
        self.assertEqual(segment["type"], "TEXT")
        self.assertIn("PDF page one content", segment["text"])
        self.assertEqual(segment["locator"]["pageNo"], 1)
        self.assertEqual(result.metadata["pages"], 1)

    @unittest.skipUnless(HAS_PIL, "Pillow not installed")
    def test_image_without_ocr_uses_filename_placeholder(self):
        from PIL import Image

        path = self.temp_dir / "picture.png"
        Image.new("RGB", (32, 16), "white").save(str(path))
        context = ParseContext(
            filename="picture.png",
            extension="png",
            modality="IMAGE",
            ocr_enabled=False,
        )
        result = parse_file(path, context)
        self.assert_ir_schema(result.ir, "IMAGE")
        self.assertEqual(len(result.ir["segments"]), 1)
        segment = result.ir["segments"][0]
        self.assertEqual(segment["type"], "IMAGE")
        self.assertEqual(segment["text"], "IMAGE: picture.png")
        self.assertEqual(segment["metadata"], {"width": 32, "height": 16})
        self.assertEqual(result.metadata["width"], 32)
        self.assertEqual(result.metadata["height"], 16)

    @unittest.skipUnless(HAS_PIL, "Pillow not installed")
    def test_image_ocr_empty_text_fails_and_ocr_text_succeeds(self):
        from PIL import Image

        path = self.temp_dir / "picture.png"
        Image.new("RGB", (32, 16), "white").save(str(path))
        context = ParseContext(
            filename="picture.png",
            extension="png",
            modality="IMAGE",
            ocr_enabled=True,
        )
        real_import = parsers._import_optional

        class FakeEmptyTesseract:
            @staticmethod
            def image_to_string(image):
                return "   "

        class FakeTextTesseract:
            @staticmethod
            def image_to_string(image):
                return " recognized text "

        def fake_empty(name, package, purpose):
            if name == "pytesseract":
                return FakeEmptyTesseract
            return real_import(name, package, purpose)

        def fake_text(name, package, purpose):
            if name == "pytesseract":
                return FakeTextTesseract
            return real_import(name, package, purpose)

        with mock.patch.object(parsers, "_import_optional", side_effect=fake_empty):
            with self.assertRaises(ParserError) as error_context:
                parse_file(path, context)
        self.assertIn("OCR 未提取到文本", str(error_context.exception))

        with mock.patch.object(parsers, "_import_optional", side_effect=fake_text):
            result = parse_file(path, context)
        self.assert_ir_schema(result.ir, "IMAGE")
        self.assertEqual(result.ir["segments"][0]["type"], "IMAGE")
        self.assertEqual(result.ir["segments"][0]["text"], "recognized text")
        self.assertEqual(result.processor, "pillow+tesseract")


if __name__ == "__main__":
    unittest.main()
