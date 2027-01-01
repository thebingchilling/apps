#!/usr/bin/env python3
"""Writes the files that turn Titanium into a separate, locked app.

usage: patch_apk.py TITANIUM_APK OUT_DIR NEW_PACKAGE NEW_LABEL PROVIDER_CLASS

Renames the package in every compiled XML file and the resource table, changes the app's
label, and adds the lock's <provider>. Only changed files are written.
"""
import os
import re
import struct
import sys
import zipfile

OLD_PACKAGE = "io.github.jqssun.helium"
XML, STRING_POOL, RESOURCE_MAP, TABLE, TABLE_PACKAGE = 0x0003, 0x0001, 0x0180, 0x0002, 0x0200
START_TAG, END_TAG = 0x0102, 0x0103
UTF8 = 0x100
NONE = 0xFFFFFFFF
TYPE_STRING, TYPE_BOOL = 0x03, 0x12
ATTR_LABEL, ATTR_NAME, ATTR_EXPORTED, ATTR_AUTHORITIES = (
    0x01010001, 0x01010003, 0x01010010, 0x01010018)


def mentions_old(data):
    return OLD_PACKAGE.encode() in data or OLD_PACKAGE.encode("utf-16-le") in data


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


def write_length(length, utf8):
    limit = 0x7F if utf8 else 0x7FFF
    if length > limit:
        if utf8:
            return bytes([0x80 | length >> 8, length & 0xFF])
        return struct.pack("<HH", 0x8000 | length >> 16, length & 0xFFFF)
    return bytes([length]) if utf8 else struct.pack("<H", length)


def write_string(text, utf8):
    wide = text.encode("utf-16-le", "surrogatepass")
    if utf8:
        raw = text.encode("utf-8", "surrogatepass")
        return write_length(len(wide) // 2, True) + write_length(len(raw), True) + raw + b"\0"
    return write_length(len(wide) // 2, False) + wide + b"\0\0"


def read_pool(chunk):
    header, _, count, styles, flags, start, _ = struct.unpack_from("<HIIIIII", chunk, 2)
    if styles:
        sys.exit("string pools with styles aren't supported")
    utf8 = bool(flags & UTF8)
    strings = []
    for offset in struct.unpack_from(f"<{count}I", chunk, header):
        length, pos = read_length(chunk, start + offset, utf8)
        if utf8:
            length, pos = read_length(chunk, pos, True)
            strings.append(chunk[pos:pos + length].decode("utf-8", "surrogatepass"))
        else:
            strings.append(chunk[pos:pos + length * 2].decode("utf-16-le", "surrogatepass"))
    return strings, utf8


def write_pool(strings, utf8):
    offsets, body = [], bytearray()
    for text in strings:
        offsets.append(len(body))
        body += write_string(text, utf8)
    body += b"\0" * (-len(body) % 4)
    start = 28 + 4 * len(offsets)
    return struct.pack(
        "<HHIIIIII", STRING_POOL, 28, start + len(body), len(offsets), 0,
        UTF8 if utf8 else 0, start, 0
    ) + struct.pack(f"<{len(offsets)}I", *offsets) + bytes(body)


class CompiledXml:
    def __init__(self, data):
        kind, self.header, size = struct.unpack_from("<HHI", data)
        if kind != XML or size != len(data):
            sys.exit("not a compiled XML file")
        self.chunks, pos = [], self.header
        while pos < size:
            kind, _, length = struct.unpack_from("<HHI", data, pos)
            self.chunks.append((kind, bytearray(data[pos:pos + length])))
            pos += length
        self.pool = next(i for i, (kind, _) in enumerate(self.chunks) if kind == STRING_POOL)
        self.strings, self.utf8 = read_pool(self.chunks[self.pool][1])

    def rename(self, package):
        self.strings = [
            re.sub(rf"(?<![\w.]){re.escape(OLD_PACKAGE)}(?!\w)", package, text)
            for text in self.strings]

    def add(self, text):
        self.strings.append(text)
        return len(self.strings) - 1

    def tags(self, kind, name):
        return [i for i, (k, chunk) in enumerate(self.chunks)
                if k == kind and self.strings[struct.unpack_from("<I", chunk, 20)[0]] == name]

    def build(self):
        self.chunks[self.pool] = (STRING_POOL, write_pool(self.strings, self.utf8))
        body = b"".join(chunk for _, chunk in self.chunks)
        return struct.pack("<HHI", XML, 8, 8 + len(body)) + body


def patch_manifest(xml, package, label, provider):
    ids = next(chunk for kind, chunk in xml.chunks if kind == RESOURCE_MAP)
    ids = struct.unpack_from(f"<{(len(ids) - 8) // 4}I", ids, 8)
    (app,), (app_end,) = (xml.tags(kind, "application") for kind in (START_TAG, END_TAG))

    chunk = xml.chunks[app][1]
    start, step, count = struct.unpack_from("<HHH", chunk, 24)
    for at in range(16 + start, 16 + start + count * step, step):
        namespace, name = struct.unpack_from("<II", chunk, at)
        if name < len(ids) and ids[name] == ATTR_LABEL:
            text = xml.add(label)
            struct.pack_into("<IHBBI", chunk, at + 8, text, 8, 0, TYPE_STRING, text)
            break
    else:
        sys.exit("<application> has no label")

    def attribute(res_id, raw, value_type, value):
        return struct.pack("<IIIHBBI", namespace, ids.index(res_id), raw, 8, 0, value_type, value)

    # Android looks attributes up by resource ID, so they have to stay in that order.
    provider, authority = xml.add(provider), xml.add(package + ".lock")
    attributes = (
        attribute(ATTR_NAME, provider, TYPE_STRING, provider)
        + attribute(ATTR_EXPORTED, NONE, TYPE_BOOL, 0)
        + attribute(ATTR_AUTHORITIES, authority, TYPE_STRING, authority))
    tag, = struct.unpack_from("<I", xml.chunks[xml.tags(START_TAG, "provider")[0]][1], 20)
    xml.chunks[app_end:app_end] = [
        (START_TAG, struct.pack("<HHIIIIIHHHHHH", START_TAG, 16, 36 + len(attributes),
                                0, NONE, NONE, tag, 20, 20, 3, 0, 0, 0) + attributes),
        (END_TAG, struct.pack("<HHIIIII", END_TAG, 16, 24, 0, NONE, NONE, tag))]


def rename_table(data, package):
    data = bytearray(data)
    kind, pos, size = struct.unpack_from("<HHI", data)
    if kind != TABLE:
        sys.exit("not a resource table")
    while pos < size:
        kind, _, length = struct.unpack_from("<HHI", data, pos)
        if kind == TABLE_PACKAGE:
            name = data[pos + 12:pos + 268].decode("utf-16-le").split("\0")[0]
            if name == OLD_PACKAGE:
                data[pos + 12:pos + 268] = package.encode("utf-16-le").ljust(256, b"\0")
        pos += length
    return bytes(data)


def main(apk, out, package, label, provider):
    with zipfile.ZipFile(apk) as source:
        for name in source.namelist():
            if name.startswith("META-INF/"):
                continue
            data = source.read(name)
            if name.endswith(".dex"):
                # The compiler's build note names the package, but nothing reads it.
                data = data.replace(f"({OLD_PACKAGE})".encode(), b"")
            if not mentions_old(data):
                continue
            if name == "resources.arsc":
                data = rename_table(data, package)
            elif name.endswith(".xml"):
                xml = CompiledXml(data)
                xml.rename(package)
                if name == "AndroidManifest.xml":
                    patch_manifest(xml, package, label, provider)
                data = xml.build()
            if mentions_old(data):
                sys.exit(f"{name} still mentions {OLD_PACKAGE}")
            target = os.path.join(out, name)
            os.makedirs(os.path.dirname(target), exist_ok=True)
            with open(target, "wb") as f:
                f.write(data)
            print("changed", name)


if __name__ == "__main__":
    main(*sys.argv[1:])
