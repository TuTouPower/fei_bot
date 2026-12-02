#!/usr/bin/env python3
"""Prepare the pinned Espressif WakeNet9 models for the ESP-SR flash partition."""

import argparse
import hashlib
import logging
import struct
import time
from pathlib import Path
from urllib.error import URLError
from urllib.request import urlopen

REVISION = "bb552f1a559396a17681299cb3e199a0f1a4520a"
SOURCE = f"https://raw.githubusercontent.com/espressif/esp-sr/{REVISION}/model/wakenet_model"
FILES = ("_MODEL_INFO_", "wn9_index", "wn9_data")
DIGESTS = {
    "wn9_nihaoxiaozhi_tts": (
        "058c04f027862ab745c056b8c8d896396b1cf871e0a8098537610f1a0e16a108",
        "b463a5051d01bddc1f5723cddc8f3d5f11a6c750106694ca4aa0c8fdc235032c",
        "3bd2998013971a5999ca024745bf282381ce93c1ac79468a674abfe3d91399d8",
    ),
    "wn9_sophia_tts": (
        "c29156a2ffd89d1518a2ca9abeff1073d8db8adf14ba48ce543d226cdd6e102d",
        "b463a5051d01bddc1f5723cddc8f3d5f11a6c750106694ca4aa0c8fdc235032c",
        "14ac3771e6731b616cbe45e2a3a94a205162b8baf3f00f803d59e8f95e7ceb16",
    ),
    "wn9_hiandy_tts2": (
        "e81f4f3cf9eb9fa6bf4df16fb87a473144d76363eae6844940559d15d8020791",
        "5810ee84beac8e73b4080a7b765e09900627ff973f2654811dd6a8557f0769b4",
        "d74dc9fe6c557b26d9439cac64817e53563a26809fe79800dbb74fde2ec75dfd",
    ),
    "wn9_hijason_tts2": (
        "bd5b737a2915cd5c55153d208de0610b2c89ab8e941e9ddc4d83e8e605c23e00",
        "b463a5051d01bddc1f5723cddc8f3d5f11a6c750106694ca4aa0c8fdc235032c",
        "c0c318c1b92a753826d0d7e0897dc4059f67a577a839f137be290400fd65f646",
    ),
    "wn9_hijoy_tts": (
        "2bc021ade56df1be648923d4a17eae3bab219d87fbfa6e7c3bd02ec620bb2443",
        "b463a5051d01bddc1f5723cddc8f3d5f11a6c750106694ca4aa0c8fdc235032c",
        "ad7dbe072d350534fc0d1cbc53b6e61185f392f49d0f29d953d1671b376b8a6e",
    ),
    "wn9_hitelly_tts": (
        "92abc933699917b47c24ddfa286cb7b9dbf79dadc2c23755afe3d3ed77495232",
        "b463a5051d01bddc1f5723cddc8f3d5f11a6c750106694ca4aa0c8fdc235032c",
        "c8244b9b10d3d390f1ecef0e36b934e947f065096db1e20bd440c598a7f48fec",
    ),
    "wn9_hijolly_tts2": (
        "b60afda42ee880458d3333d6201ef7be43523c1647dc0c3d3725a549fb9cb86f",
        "f13338e279d66ecbac972424a3be4c6184708e6019b9aae613243e83bc6230f9",
        "ae4f7e02115321065c12d33b28e44c95be980e207f93a57f8e22210324e1ac35",
    ),
    "wn9_xiaoyutongxue_tts2": (
        "f0e6e958c6817b4191f903cc6b39f5940c47f92c581f18dae433bdf3d5cf35e2",
        "b463a5051d01bddc1f5723cddc8f3d5f11a6c750106694ca4aa0c8fdc235032c",
        "f4495bdd22352e959c8cfa0e4c5b3b1f382ea6af13616c004e660402193ed2f3",
    ),
    "wn9_hai1xiao3ou1_tts3": (
        "90eb48d2bdb56134bd4acdc3965bfb8b05a29ec1840c56de62c249cd569d337e",
        "f13338e279d66ecbac972424a3be4c6184708e6019b9aae613243e83bc6230f9",
        "f7668aa0a6f531e882860c29d7f19fb3ac6659c0aa2c80faa7ec2d46eb8a278f",
    ),
    "wn9_hai1xiao3xiang4_tts3": (
        "f0498ef4211c438030b8f1149b9e45e2d887e9d0ad298f9864acfb45934327ac",
        "5810ee84beac8e73b4080a7b765e09900627ff973f2654811dd6a8557f0769b4",
        "854f8e6b5aef06d03c64cc52fe0e02de8bfefdc84bbb7e8dbae2cd2444a5645b",
    ),
    "wn9_haixiaowu_tts": (
        "c5d6b4cb691839a563deeb04de961e3a5d299ee2c4fae4648e01960d70b68a1b",
        "b463a5051d01bddc1f5723cddc8f3d5f11a6c750106694ca4aa0c8fdc235032c",
        "47fc4a7b5b2670350f0953a1c6dbbf4f1eef237b3bc06c42fc4ee047b4c14db6",
    ),
    "wn9_hixiaoxing_tts": (
        "2d9e9645fe1592cae1299202323132d01f4781fb8f8c8432ce609dcb33bea44c",
        "b463a5051d01bddc1f5723cddc8f3d5f11a6c750106694ca4aa0c8fdc235032c",
        "e6c937f301eeae3a133e7e67739d906130e920f92829bd2fc3d46e504f435ede",
    ),
    "wn9_himiaomiao_tts": (
        "7a50f272621e2c7fd1907cbd1c1df7bbfe0d8bec5f2eb0dbc4c08fc3803c214d",
        "b463a5051d01bddc1f5723cddc8f3d5f11a6c750106694ca4aa0c8fdc235032c",
        "8f9a8ecc45d3ac234adc52c4f8b16fd71b8db864684c5d0aa8e25c58e5ef713c",
    ),
}
MODEL_OFFSET = 0x9F0000
MODEL_CAPACITY = 0x600000


def atomic_write(path, data):
    temporary = path.with_suffix(path.suffix + ".tmp")
    temporary.write_bytes(data)
    temporary.replace(path)


def model_file(cache, model, name, digest, download):
    path = cache / model / name
    if path.is_file():
        data = path.read_bytes()
        if hashlib.sha256(data).hexdigest() == digest:
            return data
    if not download:
        raise ValueError(f"Missing or invalid cached model file {path}. Run once with --download-models.")
    url = f"{SOURCE}/{model}/{name}"
    for attempt in range(3):
        try:
            with urlopen(url, timeout=20) as response:
                data = response.read()
            break
        except (URLError, OSError):
            if attempt == 2:
                raise
            time.sleep(2 ** attempt)
    if hashlib.sha256(data).hexdigest() != digest:
        raise ValueError(f"Unexpected SHA-256 for {model}/{name}")
    path.parent.mkdir(parents=True, exist_ok=True)
    atomic_write(path, data)
    return data


def pack(cache, download=False):
    # ESP-SR pack_model.py format: little-endian count, fixed-width names,
    # file offsets and lengths, followed by the raw model files.
    offset = 4 + len(DIGESTS) * (36 + 40 * len(FILES))
    header = bytearray(struct.pack("<I", len(DIGESTS)))
    payload = bytearray()
    for model, digests in DIGESTS.items():
        header += struct.pack("<32sI", model.encode("ascii"), len(FILES))
        for name, digest in zip(FILES, digests, strict=True):
            data = model_file(cache, model, name, digest, download)
            header += struct.pack("<32sII", name.encode("ascii"), offset + len(payload), len(data))
            payload += data
    if len(header) != offset or len(header) + len(payload) > MODEL_CAPACITY:
        raise ValueError("Invalid ESP-SR model image size")
    return header + payload


def install(build, image):
    table = (build / "hid_bridge.ino.partitions.bin").read_bytes()
    for magic, kind, _, offset, capacity, label, _ in struct.iter_unpack("<HBBII16sI", table):
        if magic == 0x50AA and kind == 1 and label.rstrip(b"\0") == b"model":
            if (offset, capacity) == (MODEL_OFFSET, MODEL_CAPACITY):
                break
    else:
        raise ValueError("The firmware partition table does not match the ESP-SR model layout")
    merged_path = build / "hid_bridge.ino.merged.bin"
    merged = bytearray(merged_path.read_bytes())
    if len(merged) != 16 * 1024 * 1024:
        raise ValueError("Expected a merged image for 16 MiB ESP32-S3 flash")
    merged[MODEL_OFFSET:MODEL_OFFSET + len(image)] = image
    atomic_write(build / "srmodels.bin", image)
    atomic_write(merged_path, merged)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", required=True, type=Path)
    parser.add_argument("--build", required=True, type=Path)
    parser.add_argument("--download", action="store_true")
    args = parser.parse_args()
    try:
        install(args.build, pack(args.cache, args.download))
    except (OSError, ValueError, struct.error) as exc:
        parser.exit(1, f"{exc}\n")
    logging.basicConfig(level=logging.INFO, format="%(message)s")
    logging.info("ESP-SR model image added to %s", args.build)


if __name__ == "__main__":
    main()
