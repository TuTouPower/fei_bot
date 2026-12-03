import hashlib
import json
import struct
from pathlib import Path

import pytest

import firmware_flash as ff


def _make_partition_entry(name: str, ptype: int, subtype: int, offset: int, size: int) -> bytes:
    encoded = name.encode("ascii")[:16].ljust(16, b"\x00")
    return ff.PARTITION_MAGIC + struct.pack("<BBII", ptype, subtype, offset, size) + encoded + b"\x00\x00\x00\x00"


def _make_partition_table(entries: list[bytes], *, include_md5: bool = True, corrupt_md5: bool = False) -> bytes:
    raw = b"".join(entries)
    if include_md5:
        digest = hashlib.md5(raw).digest()
        if corrupt_md5:
            digest = bytes([digest[0] ^ 0xFF]) + digest[1:]
        raw += ff.MD5_MAGIC + (b"\xff" * 14) + digest
    return raw


def _write_fake_flash_image(
    path: Path,
    *,
    flash_size: int = 0x20000,
    nvs_offset: int = ff.EXPECTED_NVS_OFFSET,
    nvs_size: int = ff.EXPECTED_NVS_SIZE,
    include_nvs: bool = True,
    include_md5: bool = True,
    corrupt_md5: bool = False,
) -> Path:
    data = bytearray(b"\xff" * flash_size)
    entries = []
    if include_nvs:
        entries.append(_make_partition_entry("nvs", 0x01, 0x02, nvs_offset, nvs_size))
    entries.append(_make_partition_entry("app0", 0x00, 0x10, 0x10000, 0x10000))
    table = _make_partition_table(entries, include_md5=include_md5, corrupt_md5=corrupt_md5)
    data[ff.PARTITION_TABLE_OFFSET : ff.PARTITION_TABLE_OFFSET + len(table)] = table
    path.write_bytes(bytes(data))
    return path


def _write_verified_backup(tmp_path: Path, name: str = "backup.bin", **kwargs) -> Path:
    flash_size = kwargs.get("flash_size", 0x20000)
    backup = _write_fake_flash_image(tmp_path / name, **kwargs)
    meta = {
        "flash_size": flash_size,
        "sha256": ff.sha256_file(backup),
    }
    ff.manifest_path_for(backup).write_text(json.dumps(meta), encoding="utf-8")
    return backup


def _write_build_artifacts(
    build_dir: Path,
    *,
    include_nvs: bool = True,
    include_model: bool = True,
    nvs_size: int = ff.EXPECTED_NVS_SIZE,
    model_offset: int = ff.MODEL_OFFSET,
) -> Path:
    build_dir.mkdir(parents=True, exist_ok=True)
    for filename in (
        "hid_bridge.ino.merged.bin",
        "hid_bridge.ino.bootloader.bin",
        "hid_bridge.ino.bin",
        "srmodels.bin",
    ):
        (build_dir / filename).write_bytes(b"\x00" * 64)
    entries = []
    if include_nvs:
        entries.append(_make_partition_entry("nvs", 0x01, 0x02, ff.EXPECTED_NVS_OFFSET, nvs_size))
    entries.append(_make_partition_entry("app0", 0x00, 0x10, ff.APP_OFFSET, 0x300000))
    if include_model:
        entries.append(_make_partition_entry("model", 0x01, 0x82, model_offset, 0x600000))
    (build_dir / "hid_bridge.ino.partitions.bin").write_bytes(_make_partition_table(entries))
    return build_dir


def test_backup_creates_verified_image_and_manifest(tmp_path):
    output = tmp_path / "backups" / "board.bin"
    recorded = []

    def fake_runner(cmd):
        recorded.append(cmd)
        _write_fake_flash_image(output, flash_size=0x20000)

    info = ff.run_backup(
        "/dev/cu.usbmodem1",
        output,
        flash_size=0x20000,
        runner=fake_runner,
    )

    assert len(recorded) == 1
    assert "read-flash" in recorded[0]
    assert info["flash_size"] == 0x20000
    assert info["nvs_compatible"] is True
    assert ff.manifest_path_for(output).is_file()


def test_verify_backup_rejects_corrupted_size_hash_or_partition_table(tmp_path):
    valid = _write_verified_backup(tmp_path, "valid.bin")
    info = ff.verify_backup(valid, expected_size=0x20000)
    assert info["nvs_compatible"] is True

    tampered = _write_verified_backup(tmp_path, "tampered.bin")
    raw = bytearray(tampered.read_bytes())
    raw[0] ^= 0x01
    tampered.write_bytes(bytes(raw))
    with pytest.raises(ff.FlashError, match="SHA-256"):
        ff.verify_backup(tampered, expected_size=0x20000)

    with pytest.raises(ff.FlashError, match="大小不匹配"):
        ff.verify_backup(valid, expected_size=0x40000)

    no_md5 = _write_verified_backup(tmp_path, "no_md5.bin", include_md5=False)
    with pytest.raises(ff.FlashError, match="MD5"):
        ff.verify_backup(no_md5, expected_size=0x20000)

    bad_md5 = _write_verified_backup(tmp_path, "bad_md5.bin", corrupt_md5=True)
    with pytest.raises(ff.FlashError, match="MD5"):
        ff.verify_backup(bad_md5, expected_size=0x20000)

    no_meta = _write_fake_flash_image(tmp_path / "no_meta.bin")
    with pytest.raises(ff.FlashError, match="校验清单"):
        ff.verify_backup(no_meta, expected_size=0x20000)


def test_flash_fresh_requires_verified_backup_or_explicit_blank_board(tmp_path):
    build_dir = _write_build_artifacts(tmp_path / "build")
    recorded = []

    with pytest.raises(ff.FlashError, match="--backup"):
        ff.run_flash(
            "/dev/cu.usbmodem1",
            build_dir,
            mode="fresh",
            flash_size=0x20000,
            runner=recorded.append,
        )
    assert recorded == []

    cmd = ff.run_flash(
        "/dev/cu.usbmodem1",
        build_dir,
        mode="fresh",
        blank_board=True,
        flash_size=0x20000,
        runner=recorded.append,
    )
    assert cmd[-2:] == ["0x0", str(build_dir / "hid_bridge.ino.merged.bin")]

    recorded.clear()
    backup = _write_verified_backup(tmp_path, "valid.bin")
    cmd = ff.run_flash(
        "/dev/cu.usbmodem1",
        build_dir,
        mode="fresh",
        backup=backup,
        flash_size=0x20000,
        runner=recorded.append,
    )
    assert len(recorded) == 1
    assert cmd[-1] == str(build_dir / "hid_bridge.ino.merged.bin")


def test_flash_preserve_nvs_requires_compatible_nvs_and_skips_nvs_offset(tmp_path):
    build_dir = _write_build_artifacts(tmp_path / "build")
    recorded = []

    with pytest.raises(ff.FlashError, match="preserve-nvs"):
        ff.run_flash(
            "/dev/cu.usbmodem1",
            build_dir,
            mode="preserve-nvs",
            flash_size=0x20000,
            runner=recorded.append,
        )

    bad_nvs = _write_verified_backup(tmp_path, "bad_nvs.bin", nvs_size=0x4000)
    with pytest.raises(ff.FlashError, match="0x9000/0x5000"):
        ff.run_flash(
            "/dev/cu.usbmodem1",
            build_dir,
            mode="preserve-nvs",
            backup=bad_nvs,
            flash_size=0x20000,
            runner=recorded.append,
        )
    assert recorded == []

    good_nvs = _write_verified_backup(tmp_path, "good_nvs.bin")
    cmd = ff.run_flash(
        "/dev/cu.usbmodem1",
        build_dir,
        mode="preserve-nvs",
        backup=good_nvs,
        flash_size=0x20000,
        runner=recorded.append,
    )
    assert len(recorded) == 1
    assert "0x9000" not in cmd
    assert "0x8000" in cmd
    assert "0x10000" in cmd
    assert "0x9f0000" in cmd


def test_flash_preserve_nvs_rejects_mismatched_target_partition_table(tmp_path):
    good_backup = _write_verified_backup(tmp_path, "good.bin")
    recorded = []

    bad_model_build = _write_build_artifacts(tmp_path / "bad_model", model_offset=0x800000)
    with pytest.raises(ff.FlashError, match="model"):
        ff.run_flash(
            "/dev/cu.usbmodem1",
            bad_model_build,
            mode="preserve-nvs",
            backup=good_backup,
            flash_size=0x20000,
            runner=recorded.append,
        )

    bad_nvs_build = _write_build_artifacts(tmp_path / "bad_nvs", nvs_size=0x4000)
    with pytest.raises(ff.FlashError, match="nvs"):
        ff.run_flash(
            "/dev/cu.usbmodem1",
            bad_nvs_build,
            mode="preserve-nvs",
            backup=good_backup,
            flash_size=0x20000,
            runner=recorded.append,
        )
    assert recorded == []


def test_flash_rejects_corrupted_backup_and_missing_artifacts_and_cli_dispatches(tmp_path, monkeypatch, capsys):
    build_dir = _write_build_artifacts(tmp_path / "build")
    corrupt_backup = _write_verified_backup(tmp_path, "corrupt.bin")
    raw = bytearray(corrupt_backup.read_bytes())
    raw[0] ^= 0xAA
    corrupt_backup.write_bytes(bytes(raw))
    recorded = []

    with pytest.raises(ff.FlashError, match="SHA-256"):
        ff.run_flash(
            "/dev/cu.usbmodem1",
            build_dir,
            mode="fresh",
            backup=corrupt_backup,
            flash_size=0x20000,
            runner=recorded.append,
        )

    missing_merged = _write_build_artifacts(tmp_path / "missing_merged")
    (missing_merged / "hid_bridge.ino.merged.bin").unlink()
    with pytest.raises(ff.FlashError, match="缺少合一镜像产物"):
        ff.run_flash(
            "/dev/cu.usbmodem1",
            missing_merged,
            mode="fresh",
            blank_board=True,
            flash_size=0x20000,
            runner=recorded.append,
        )

    missing_seg = _write_build_artifacts(tmp_path / "missing_seg")
    (missing_seg / "srmodels.bin").unlink()
    valid_backup = _write_verified_backup(tmp_path, "valid.bin")
    with pytest.raises(ff.FlashError, match="缺少分段刷写产物"):
        ff.run_flash(
            "/dev/cu.usbmodem1",
            missing_seg,
            mode="preserve-nvs",
            backup=valid_backup,
            flash_size=0x20000,
            runner=recorded.append,
        )
    assert recorded == []

    monkeypatch.setattr(ff, "_default_runner", recorded.append)
    rc = ff.main(
        [
            "flash",
            "--port",
            "/dev/cu.usbmodem1",
            "--build-dir",
            str(build_dir),
            "--mode",
            "fresh",
            "--blank-board",
        ]
    )
    assert rc == 0
    assert json.loads(capsys.readouterr().out)["flashed"] is True
    assert len(recorded) == 1

    with pytest.raises(SystemExit) as excinfo:
        ff.main(["verify-backup", "--backup", str(tmp_path / "nonexistent.bin")])
    assert "备份文件不存在" in str(excinfo.value)


def test_rollback_verifies_backup_writes_and_runs_verify_flash(tmp_path):
    recorded = []
    backup = _write_verified_backup(tmp_path, "good.bin")

    info = ff.run_rollback(
        "/dev/cu.usbmodem1",
        backup,
        flash_size=0x20000,
        runner=recorded.append,
    )

    assert info["nvs_compatible"] is True
    assert len(recorded) == 2
    assert "write-flash" in recorded[0]
    assert recorded[0][-2:] == ["0x0", str(backup)]
    assert "verify-flash" in recorded[1]
    assert recorded[1][-2:] == ["0x0", str(backup)]

    recorded.clear()
    raw = bytearray(backup.read_bytes())
    raw[10] ^= 0xFF
    backup.write_bytes(bytes(raw))
    with pytest.raises(ff.FlashError, match="SHA-256"):
        ff.run_rollback(
            "/dev/cu.usbmodem1",
            backup,
            flash_size=0x20000,
            runner=recorded.append,
        )
    assert recorded == []
