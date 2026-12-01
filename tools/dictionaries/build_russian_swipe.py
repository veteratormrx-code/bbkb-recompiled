"""Reindex the bundled ru-common.bbd by first/last key for gesture recognition."""

import math
import struct
import zlib
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2] / "app/src/main/assets/bbmodern"
ALPHABET = "абвгдежзийклмнопрстуфхцчшщъыьэюяё"


def build(source: bytes) -> bytes:
    magic, count = struct.unpack_from(">4sI", source)
    if magic != b"RUL1":
        raise ValueError("Expected a RUL1 lexicon")
    words = {}
    cursor = 8
    for _ in range(count):
        prefix_size, = struct.unpack_from(">H", source, cursor)
        cursor += 2 + prefix_size
        start, size = struct.unpack_from(">II", source, cursor)
        cursor += 8
        for line in zlib.decompress(source[start:start + size]).decode("utf-8").splitlines():
            word, frequency = line.split("\t")
            if 2 <= len(word) <= 32 and all(letter in ALPHABET for letter in word):
                words[word] = max(words.get(word, 0), int(frequency))

    buckets = [bytearray() for _ in range(len(ALPHABET) ** 2)]
    for word, frequency in sorted(words.items(), key=lambda item: (-item[1], item[0])):
        letters = bytes(ALPHABET.index(letter) for letter in word)
        bucket = buckets[letters[0] * len(ALPHABET) + letters[-1]]
        bucket.extend((len(letters), round(10 * math.log10(max(1, frequency)))))
        bucket.extend(letters)

    offsets = [0]
    for bucket in buckets:
        offsets.append(offsets[-1] + len(bucket))
    return b"RUS1" + struct.pack(f"<{len(offsets)}I", *offsets) + b"".join(buckets)


if __name__ == "__main__":
    (ROOT / "ru-swipe.bin").write_bytes(build((ROOT / "ru-common.bbd").read_bytes()))
