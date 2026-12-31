#!/usr/bin/env python3
"""Adds the lock's <provider> to a compiled AndroidManifest.xml.

usage: patch_manifest.py IN OUT PROVIDER_CLASS AUTHORITY_SUFFIX

Only the new strings and the new element are added; everything else is copied unchanged.
"""
import struct
import sys

XML, STRING_POOL, RESOURCE_MAP = 0x0003, 0x0001, 0x0180
START_TAG, END_TAG = 0x0102, 0x0103
UTF8 = 0x100
NONE = 0xFFFFFFFF
TYPE_STRING, TYPE_BOOL = 0x03, 0x12
ATTR_NAME, ATTR_EXPORTED, ATTR_AUTHORITIES = 0x01010003, 0x01010010, 0x01010018


def read_length(data, pos, utf8):
    if utf8:
        first = data[pos]
        if first & 0x80:
            return (first & 0x7F) << 8 | data[pos + 1], pos + 2
        return first, pos + 1
    first, = struct.unpack_from("<H", data, pos)
    if first & 0x8000:
        second, = struct.unpack_from("<H", data, pos + 2)
        return (first & 0x7FFF) << 16 | second, pos + 4
    return first, pos + 2


def write_string(text, utf8):
    if utf8:
        raw = text.encode()
        assert len(raw) < 0x80 and raw.isascii()
        return bytes([len(raw), len(raw)]) + raw + b"\0"
    raw = text.encode("utf-16-le")
    return struct.pack("<H", len(raw) // 2) + raw + b"\0\0"


def parse_pool(chunk):
    header, _, count, styles, flags, start, _ = struct.unpack_from("<HIIIIII", chunk, 2)
    if styles:
        sys.exit("manifest string pool has styles, which this script doesn't support")
    utf8 = bool(flags & UTF8)
    offsets = struct.unpack_from(f"<{count}I", chunk, header)
    strings = []
    for offset in offsets:
        length, pos = read_length(chunk, start + offset, utf8)
        if utf8:
            length, pos = read_length(chunk, pos, True)
            strings.append(chunk[pos:pos + length].decode("utf-8", "surrogatepass"))
        else:
            strings.append(chunk[pos:pos + length * 2].decode("utf-16-le", "surrogatepass"))
    return strings, offsets, chunk[start:], flags


def grow_pool(chunk, extra):
    """Appends strings, so existing string numbers stay the same."""
    _, offsets, body, flags = parse_pool(chunk)
    offsets = list(offsets)
    for text in extra:
        offsets.append(len(body))
        body += write_string(text, bool(flags & UTF8))
    body += b"\0" * (-len(body) % 4)
    flags &= ~1  # No longer sorted.
    start = 28 + 4 * len(offsets)
    return struct.pack(
        "<HHIIIIII", STRING_POOL, 28, start + len(body), len(offsets), 0, flags, start, 0
    ) + struct.pack(f"<{len(offsets)}I", *offsets) + body


def patch(data, provider, suffix):
    kind, header, size = struct.unpack_from("<HHI", data)
    if kind != XML or size != len(data):
        sys.exit("not a compiled Android manifest")
    chunks, pos = [], header
    while pos < size:
        kind, _, length = struct.unpack_from("<HHI", data, pos)
        chunks.append((kind, data[pos:pos + length]))
        pos += length

    pool_at = next(i for i, (kind, _) in enumerate(chunks) if kind == STRING_POOL)
    strings = parse_pool(chunks[pool_at][1])[0]
    if provider in strings:
        sys.exit("this APK already has the lock")
    ids = next(c for kind, c in chunks if kind == RESOURCE_MAP)
    ids = struct.unpack_from(f"<{(len(ids) - 8) // 4}I", ids, 8)

    def tag_name(chunk):
        return strings[struct.unpack_from("<I", chunk, 20)[0]]

    def attributes(chunk):
        start, step, count = struct.unpack_from("<HHH", chunk, 24)
        for i in range(count):
            yield struct.unpack_from("<IIIHBBI", chunk, 16 + start + i * step)

    package = next(
        strings[value]
        for kind, chunk in chunks if kind == START_TAG and tag_name(chunk) == "manifest"
        for _, name, _, _, _, _, value in attributes(chunk) if strings[name] == "package")
    authority = package + suffix

    # Copy the namespace and tag name from a provider that is already there.
    sample = next(c for kind, c in chunks if kind == START_TAG and tag_name(c) == "provider")
    tag, = struct.unpack_from("<I", sample, 20)
    android = next(a[0] for a in attributes(sample) if a[0] != NONE)

    class_ref, authority_ref = len(strings), len(strings) + 1
    chunks[pool_at] = (STRING_POOL, grow_pool(chunks[pool_at][1], [provider, authority]))

    def attribute(res_id, raw, value_type, value):
        return struct.pack("<IIIHBBI", android, ids.index(res_id), raw, 8, 0, value_type, value)

    # Android expects attributes ordered by resource ID.
    attrs = (
        attribute(ATTR_NAME, class_ref, TYPE_STRING, class_ref)
        + attribute(ATTR_EXPORTED, NONE, TYPE_BOOL, 0)
        + attribute(ATTR_AUTHORITIES, authority_ref, TYPE_STRING, authority_ref))
    start_tag = struct.pack(
        "<HHIIIIIHHHHHH", START_TAG, 16, 36 + len(attrs), 0, NONE, NONE, tag, 20, 20, 3, 0, 0, 0
    ) + attrs
    end_tag = struct.pack("<HHIIIII", END_TAG, 16, 24, 0, NONE, NONE, tag)

    end_app = [i for i, (k, c) in enumerate(chunks) if k == END_TAG and tag_name(c) == "application"]
    if len(end_app) != 1:
        sys.exit("expected exactly one <application>")
    chunks[end_app[0]:end_app[0]] = [(START_TAG, start_tag), (END_TAG, end_tag)]

    body = data[8:header] + b"".join(chunk for _, chunk in chunks)
    return struct.pack("<HHI", XML, header, 8 + len(body)) + body


if __name__ == "__main__":
    source, target, provider, suffix = sys.argv[1:]
    with open(source, "rb") as f:
        result = patch(f.read(), provider, suffix)
    with open(target, "wb") as f:
        f.write(result)
