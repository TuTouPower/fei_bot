#!/usr/bin/env python3
"""ESP32-S3 合一固件的带保护刷写、全盘备份校验与回滚入口。"""

from __future__ import annotations

import argparse
import hashlib
import json
import struct
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_FLASH_SIZE = 16 * 1024 * 1024
PARTITION_TABLE_OFFSET = 0x8000
PARTITION_ENTRY_SIZE = 32
PARTITION_TABLE_MAX_ENTRIES = 95
PARTITION_MAGIC = b"\xaa\x50"
MD5_MAGIC = b"\xeb\xeb"
EXPECTED_NVS_OFFSET = 0x9000
EXPECTED_NVS_SIZE = 0x5000
APP_OFFSET = 0x10000
MODEL_OFFSET = 0x9F0000


class FlashError(Exception):
    pass


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def manifest_path_for(backup_path: Path) -> Path:
    return Path(f"{backup_path}.meta.json")


def parse_partition_table(table_bytes: bytes) -> list[dict]:
    if len(table_bytes) < PARTITION_ENTRY_SIZE:
        raise FlashError("分区表数据长度不足")
    entries = []
    md5_seen = False
    raw_entries = bytearray()
    for index in range(PARTITION_TABLE_MAX_ENTRIES):
        start = index * PARTITION_ENTRY_SIZE
        chunk = table_bytes[start : start + PARTITION_ENTRY_SIZE]
        if len(chunk) < PARTITION_ENTRY_SIZE:
            break
        if chunk == b"\xff" * PARTITION_ENTRY_SIZE:
            break
        if chunk[:2] == MD5_MAGIC:
            expected_md5 = chunk[16:32]
            actual_md5 = hashlib.md5(bytes(raw_entries)).digest()
            if actual_md5 != expected_md5:
                raise FlashError("备份分区表 MD5 校验失败")
            md5_seen = True
            break
        if chunk[:2] != PARTITION_MAGIC:
            raise FlashError(f"分区表第 {index} 项魔数非法: {chunk[:2].hex()}")
        ptype, subtype, offset, size = struct.unpack("<BBII", chunk[2:12])
        name = chunk[12:28].split(b"\x00", 1)[0].decode("ascii", "replace")
        entries.append(
            {
                "name": name,
                "type": ptype,
                "subtype": subtype,
                "offset": offset,
                "size": size,
            }
        )
        raw_entries.extend(chunk)
    if not entries:
        raise FlashError("备份镜像在 0x8000 处缺少有效 ESP32 分区表")
    if not md5_seen:
        raise FlashError("备份镜像在 0x8000 处缺少分区表 MD5 校验项")
    return entries


def has_expected_nvs_layout(entries: list[dict]) -> bool:
    for entry in entries:
        if (
            entry["name"] == "nvs"
            and entry["type"] == 0x01
            and entry["subtype"] == 0x02
            and entry["offset"] == EXPECTED_NVS_OFFSET
            and entry["size"] == EXPECTED_NVS_SIZE
        ):
            return True
    return False


def has_expected_model_layout(entries: list[dict]) -> bool:
    for entry in entries:
        if (
            entry["name"] == "model"
            and entry["type"] == 0x01
            and entry["subtype"] == 0x82
            and entry["offset"] == MODEL_OFFSET
            and entry["size"] > 0
        ):
            return True
    return False


def verify_backup(backup_path: Path, expected_size: int = DEFAULT_FLASH_SIZE) -> dict:
    if not backup_path.is_file():
        raise FlashError(f"备份文件不存在: {backup_path}")
    actual_size = backup_path.stat().st_size
    if actual_size != expected_size:
        raise FlashError(f"备份文件大小不匹配: 实际 {actual_size} 字节，期望 {expected_size} 字节")
    meta_file = manifest_path_for(backup_path)
    if not meta_file.is_file():
        raise FlashError(f"缺少备份校验清单: {meta_file}")
    try:
        meta = json.loads(meta_file.read_text(encoding="utf-8"))
    except (OSError, ValueError) as error:
        raise FlashError(f"备份校验清单无法解析: {error}") from error
    if not isinstance(meta, dict):
        raise FlashError("备份校验清单格式非法")
    recorded_sha = meta.get("sha256")
    recorded_size = meta.get("flash_size")
    if recorded_size != expected_size or not isinstance(recorded_sha, str) or len(recorded_sha) != 64:
        raise FlashError("备份校验清单缺少有效 flash_size 或 sha256")
    actual_sha = sha256_file(backup_path)
    if actual_sha != recorded_sha:
        raise FlashError("备份镜像 SHA-256 校验失败，镜像已损坏或被修改")

    with backup_path.open("rb") as handle:
        handle.seek(PARTITION_TABLE_OFFSET)
        table_bytes = handle.read(PARTITION_ENTRY_SIZE * PARTITION_TABLE_MAX_ENTRIES)
    entries = parse_partition_table(table_bytes)
    return {
        "backup": str(backup_path),
        "flash_size": actual_size,
        "sha256": actual_sha,
        "partitions": entries,
        "nvs_compatible": has_expected_nvs_layout(entries),
    }


def _default_runner(cmd: list[str]) -> None:
    completed = subprocess.run(cmd, check=False)
    if completed.returncode != 0:
        raise FlashError(f"命令执行失败（退出码 {completed.returncode}）: {' '.join(cmd)}")


def run_backup(
    port: str,
    output: Path,
    *,
    baud: int = 460800,
    flash_size: int = DEFAULT_FLASH_SIZE,
    esptool: str = "esptool",
    runner=None,
) -> dict:
    run = _default_runner if runner is None else runner
    output.parent.mkdir(parents=True, exist_ok=True)
    run(
        [
            esptool,
            "--chip",
            "esp32s3",
            "--port",
            port,
            "--baud",
            str(baud),
            "read-flash",
            "0x0",
            hex(flash_size),
            str(output),
        ]
    )
    if not output.is_file() or output.stat().st_size != flash_size:
        raise FlashError("读出的 flash 备份不存在或大小不完整")
    with output.open("rb") as handle:
        handle.seek(PARTITION_TABLE_OFFSET)
        entries = parse_partition_table(handle.read(PARTITION_ENTRY_SIZE * PARTITION_TABLE_MAX_ENTRIES))
    digest = sha256_file(output)
    meta = {
        "flash_size": flash_size,
        "sha256": digest,
        "nvs_compatible": has_expected_nvs_layout(entries),
        "partitions": entries,
    }
    manifest_path_for(output).write_text(
        json.dumps(meta, ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )
    return verify_backup(output, expected_size=flash_size)


def run_flash(
    port: str,
    build_dir: Path,
    *,
    mode: str,
    backup: Path | None = None,
    blank_board: bool = False,
    baud: int = 460800,
    flash_size: int = DEFAULT_FLASH_SIZE,
    esptool: str = "esptool",
    runner=None,
) -> list[str]:
    run = _default_runner if runner is None else runner
    if mode not in ("fresh", "preserve-nvs"):
        raise FlashError(f"未知刷写模式: {mode}")
    if mode == "preserve-nvs":
        if backup is None:
            raise FlashError("preserve-nvs 模式必须先提供已校验备份以核对原分区表")
        info = verify_backup(backup, expected_size=flash_size)
        if not info["nvs_compatible"]:
            raise FlashError("原板分区表不含 0x9000/0x5000 的 nvs 分区，禁止 preserve-nvs；请确认备份后改用 fresh 模式")
    else:
        if backup is not None:
            verify_backup(backup, expected_size=flash_size)
        elif not blank_board:
            raise FlashError("fresh 模式必须提供已校验备份（--backup）或显式声明空白板（--blank-board）")

    if mode == "fresh":
        merged = build_dir / "hid_bridge.ino.merged.bin"
        if not merged.is_file():
            raise FlashError(f"缺少合一镜像产物: {merged}")
        segments = [("0x0", merged)]
    else:
        segments = [
            ("0x0", build_dir / "hid_bridge.ino.bootloader.bin"),
            (hex(PARTITION_TABLE_OFFSET), build_dir / "hid_bridge.ino.partitions.bin"),
            (hex(APP_OFFSET), build_dir / "hid_bridge.ino.bin"),
            (hex(MODEL_OFFSET), build_dir / "srmodels.bin"),
        ]
        missing = [str(path) for _, path in segments if not path.is_file()]
        if missing:
            raise FlashError(f"缺少分段刷写产物: {', '.join(missing)}")
        target_partitions = parse_partition_table(
            (build_dir / "hid_bridge.ino.partitions.bin").read_bytes()
        )
        if not has_expected_nvs_layout(target_partitions) or not has_expected_model_layout(
            target_partitions
        ):
            raise FlashError(
                "待刷写分区表缺少预期的 nvs(0x9000/0x5000) 或 model(0x9F0000) 分区，禁止 preserve-nvs 刷写"
            )

    cmd = [
        esptool,
        "--chip",
        "esp32s3",
        "--port",
        port,
        "--baud",
        str(baud),
        "write-flash",
        "-z",
        "--flash-mode",
        "dio",
        "--flash-freq",
        "80m",
        "--flash-size",
        "16MB",
    ]
    for offset, path in segments:
        cmd.extend([offset, str(path)])
    run(cmd)
    return cmd


def run_rollback(
    port: str,
    backup: Path,
    *,
    baud: int = 460800,
    flash_size: int = DEFAULT_FLASH_SIZE,
    esptool: str = "esptool",
    runner=None,
) -> dict:
    run = _default_runner if runner is None else runner
    info = verify_backup(backup, expected_size=flash_size)
    run(
        [
            esptool,
            "--chip",
            "esp32s3",
            "--port",
            port,
            "--baud",
            str(baud),
            "write-flash",
            "-z",
            "--flash-mode",
            "dio",
            "--flash-freq",
            "80m",
            "--flash-size",
            "16MB",
            "0x0",
            str(backup),
        ]
    )
    run(
        [
            esptool,
            "--chip",
            "esp32s3",
            "--port",
            port,
            "--baud",
            str(baud),
            "verify-flash",
            "0x0",
            str(backup),
        ]
    )
    return info


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="ESP32-S3 合一固件备份、带保护刷写与回滚工具")
    parser.add_argument("--esptool", default="esptool")
    parser.add_argument("--baud", type=int, default=460800)
    sub = parser.add_subparsers(dest="action", required=True)

    p_backup = sub.add_parser("backup", help="读取 16 MiB 完整 flash 并生成校验清单")
    p_backup.add_argument("--port", required=True)
    p_backup.add_argument("--output", type=Path, required=True)

    p_verify = sub.add_parser("verify-backup", help="校验全盘备份的大小、SHA-256 与分区表")
    p_verify.add_argument("--backup", type=Path, required=True)

    p_flash = sub.add_parser("flash", help="在满足备份/空白板前置条件后刷写合一镜像")
    p_flash.add_argument("--port", required=True)
    p_flash.add_argument(
        "--build-dir",
        type=Path,
        default=ROOT / "src" / "firmware" / "hid_bridge" / "build" / "unified",
    )
    p_flash.add_argument("--mode", choices=("fresh", "preserve-nvs"), required=True)
    p_flash.add_argument("--backup", type=Path)
    p_flash.add_argument("--blank-board", action="store_true")

    p_rollback = sub.add_parser("rollback", help="校验备份后全盘回写并执行 verify-flash 核验")
    p_rollback.add_argument("--port", required=True)
    p_rollback.add_argument("--backup", type=Path, required=True)
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    try:
        if args.action == "backup":
            result = run_backup(args.port, args.output, baud=args.baud, esptool=args.esptool)
        elif args.action == "verify-backup":
            result = verify_backup(args.backup)
        elif args.action == "flash":
            cmd = run_flash(
                args.port,
                args.build_dir,
                mode=args.mode,
                backup=args.backup,
                blank_board=args.blank_board,
                baud=args.baud,
                esptool=args.esptool,
            )
            result = {"flashed": True, "command": cmd}
        else:
            result = run_rollback(args.port, args.backup, baud=args.baud, esptool=args.esptool)
        print(json.dumps(result, ensure_ascii=False, indent=2))
        return 0
    except FlashError as error:
        sys.exit(str(error))


if __name__ == "__main__":
    raise SystemExit(main())
