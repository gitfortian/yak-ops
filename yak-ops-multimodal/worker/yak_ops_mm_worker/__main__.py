import argparse
import logging
import sys
from typing import List, Optional

from .client import MultimodalClient
from .runner import run_forever


def build_arg_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="python -m yak_ops_mm_worker",
        description="Yak Ops multimodal extraction worker",
    )
    parser.add_argument(
        "--once",
        action="store_true",
        help="处理至多一个任务后退出",
    )
    return parser


def main(argv: Optional[List[str]] = None) -> int:
    args = build_arg_parser().parse_args(argv)
    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s %(levelname)s %(name)s: %(message)s",
    )
    logger = logging.getLogger(__name__)
    client = MultimodalClient()
    logger.info("Worker 启动: id=%s base=%s", client.worker_id, client.base_url)
    try:
        return run_forever(client, once=args.once)
    except KeyboardInterrupt:
        logger.info("Worker 已停止")
        return 0


if __name__ == "__main__":
    sys.exit(main())
