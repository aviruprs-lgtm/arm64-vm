"""Fetch Termux ARMv7 PRoot runtime binaries and package them as Android JNI libraries.

The ARMv7 ABI is named 'arm' in Termux package indexes and 'armeabi-v7a' in Android.
All downloaded Debian packages are SHA-256 checked against the live signed repository index.
"""
import hashlib, io, pathlib, tarfile, urllib.request

REPO = "https://packages.termux.dev/apt/termux-main/"
ARCH = "arm"
ABI = "armeabi-v7a"
WANTED = {
    "usr/bin/proot": "libproot.so",
    "usr/libexec/proot/loader": "libproot-loader.so",
    "usr/lib/libtalloc.so.2.5.0": "libtalloc.so",
    "usr/lib/libandroid-shmem.so": "libandroid-shmem.so",
}
ROOT = pathlib.Path("app/src/main/jniLibs") / ABI


def package_index():
    url = f"{REPO}dists/stable/main/binary-{ARCH}/Packages"
    data = urllib.request.urlopen(url, timeout=45).read().decode()
    result = {}
    for stanza in data.split("\\n\\n"):
        fields = {}
        for line in stanza.splitlines():
            if ": " in line:
                k, v = line.split(": ", 1)
                fields[k] = v
        if fields.get("Package"):
            result[fields["Package"]] = fields
    return result


def deb_files(data):
    pos = 8
    while pos < len(data):
        header = data[pos:pos + 60]
        if len(header) < 60:
            break
        name = header[:16].decode().strip()
        size = int(header[48:58].decode().strip())
        body = data[pos + 60:pos + 60 + size]
        pos += 60 + size + (size & 1)
        if name.startswith("data.tar"):
            with tarfile.open(fileobj=io.BytesIO(body)) as archive:
                for member in archive.getmembers():
                    if member.isfile():
                        path = member.name.split("com.termux/files/", 1)[-1]
                        yield path, archive.extractfile(member).read()


index = package_index()
ROOT.mkdir(parents=True, exist_ok=True)
for package in ("proot", "libtalloc", "libandroid-shmem"):
    meta = index.get(package)
    if not meta:
        raise SystemExit(f"ARMv7 Termux package is unavailable: {package}")
    blob = urllib.request.urlopen(REPO + meta["Filename"], timeout=60).read()
    digest = hashlib.sha256(blob).hexdigest()
    if digest != meta["SHA256"]:
        raise SystemExit(f"SHA-256 mismatch for {package}: {digest}")
    found = set()
    for path, content in deb_files(blob):
        if path in WANTED:
            if path.endswith("libtalloc.so.2.5.0"):
                content = content.replace(b"libtalloc.so.2\\0", b"libtalloc.so\\0\\0\\0")
            (ROOT / WANTED[path]).write_bytes(content)
            found.add(path)
    missing = set(WANTED) - found
    # Packages contain different subsets of the four runtime files.
    print(f"Fetched {package} {meta['Version']} for {ABI}; extracted {sorted(found)}")
for name in WANTED.values():
    path = ROOT / name
    if not path.is_file() or path.stat().st_size == 0:
        raise SystemExit(f"Missing required ARMv7 runtime library: {path}")
