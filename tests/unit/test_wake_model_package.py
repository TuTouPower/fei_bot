import hashlib
import re
import struct
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts"))
import pack_wake_models as models


def test_package_indexes_all_runtime_models():
    header = (ROOT / "src/firmware/hid_bridge/wake_selection.h").read_text()
    assert set(models.DIGESTS) == set(re.findall(r'"(wn9_\w+)"', header))


def test_partitions_csv_matches_model_layout():
    rows = {}
    for line in (ROOT / "src/firmware/hid_bridge/partitions.csv").read_text().splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        cols = [c.strip() for c in line.split(",")]
        rows[cols[0]] = (int(cols[3], 0), int(cols[4], 0))
    assert rows["nvs"] == (0x9000, 0x5000)
    assert rows["model"] == (models.MODEL_OFFSET, models.MODEL_CAPACITY)


def test_cached_models_pack_into_the_flash_partition(tmp_path, monkeypatch):
    sources = {"wn9_test": (b"metadata", b"index", b"weights")}
    records = {}
    for model, payloads in sources.items():
        folder = tmp_path / model
        folder.mkdir()
        records[model] = tuple(hashlib.sha256(data).hexdigest() for data in payloads)
        for name, data in zip(models.FILES, payloads, strict=True):
            (folder / name).write_bytes(data)
    monkeypatch.setattr(models, "DIGESTS", records)
    image = models.pack(tmp_path)
    assert struct.unpack_from("<I", image) == (1,)
    model, count = struct.unpack_from("<32sI", image, 4)
    assert model.rstrip(b"\0") == b"wn9_test" and count == 3
    for index, name in enumerate(models.FILES):
        file, start, length = struct.unpack_from("<32sII", image, 40 + index * 40)
        assert file.rstrip(b"\0") == name.encode()
        assert image[start:start + length] == sources["wn9_test"][index]

    table = tmp_path / "hid_bridge.ino.partitions.bin"
    merged = tmp_path / "hid_bridge.ino.merged.bin"
    table.write_bytes(struct.pack("<HBBII16sI", 0x50AA, 1, 0x82, models.MODEL_OFFSET,
                                  models.MODEL_CAPACITY, b"model", 0))
    merged.write_bytes(b"\xff" * (16 * 1024 * 1024))
    models.install(tmp_path, image)
    assert (tmp_path / "srmodels.bin").read_bytes() == image
    with merged.open("rb") as binary:
        binary.seek(models.MODEL_OFFSET)
        assert binary.read(len(image)) == image

    (tmp_path / "wn9_test" / "wn9_data").write_bytes(b"wrong model")
    with pytest.raises(ValueError, match="invalid cached model file"):
        models.pack(tmp_path)

    table.write_bytes(struct.pack("<HBBII16sI", 0x50AA, 1, 0x82, 0xC10000, 0x3E0000, b"model", 0))
    with pytest.raises(ValueError, match="partition table does not match"):
        models.install(tmp_path, image)
