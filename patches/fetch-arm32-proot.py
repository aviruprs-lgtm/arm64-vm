"""Restore a pinned, checksum-verified Termux ARMv7 PRoot runtime.

The upstream Termux rolling package index no longer exposes the legacy ARM package set.
This pulls a pinned mirror archive and verifies every binary before packaging it.
"""
import hashlib, io, pathlib, tarfile, urllib.request

ARCHIVE_URL = "https://raw.githubusercontent.com/Chevey339/kelivo/master/dependencies/termux/proot-5.1.107.92.tar.xz"
ABI = "armeabi-v7a"
ROOT = pathlib.Path("app/src/main/jniLibs") / ABI
EXPECTED = {
    "libproot_exec.so": "efb41b19b15aaa13b4498cde3ca051fed8e2c39ae5d8d21f308c07934a0eb215",
    "libproot_loader.so": "c64fcdc4e487ac6ec39955faf0049235258cbe284a6255797945817dd7c36198",
    "libtalloc.so": "3dcee54ca8c49689d1324269af92bc322cdbdadea801830cb7ff8516e74758c5",
    "libandroid-shmem.so": "ef35602fa6c8bca9081af1594fabeacbd98b6e8921dd6be54484291933b8040f",
}
RENAMES = {
    "libproot_exec.so": "libproot.so",
    "libproot_loader.so": "libproot-loader.so",
    "libtalloc.so": "libtalloc.so",
    "libandroid-shmem.so": "libandroid-shmem.so",
}

print(f"Downloading pinned ARMv7 PRoot runtime from {ARCHIVE_URL}")
archive_bytes = urllib.request.urlopen(ARCHIVE_URL, timeout=90).read()
with tarfile.open(fileobj=io.BytesIO(archive_bytes), mode="r:xz") as archive:
    members = archive.getmembers()
    ROOT.mkdir(parents=True, exist_ok=True)
    for source_name, expected in EXPECTED.items():
        suffix = f"{ABI}/{source_name}"
        matches = [m for m in members if m.isfile() and m.name.endswith(suffix)]
        if len(matches) != 1:
            raise SystemExit(f"Expected exactly one archived {suffix}; found {len(matches)}")
        member = matches[0]
        data = archive.extractfile(member).read()
        actual = hashlib.sha256(data).hexdigest()
        if actual != expected:
            raise SystemExit(f"SHA-256 mismatch for {source_name}: {actual}")
        target = ROOT / RENAMES[source_name]
        target.write_bytes(data)
        target.chmod(0o755)
        print(f"Verified {source_name} -> {target}")
print("ARMv7 PRoot runtime verified and ready for APK packaging.")
