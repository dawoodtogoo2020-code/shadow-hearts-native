"""Extract and verify the executable for the owner-copy Android build."""

import hashlib
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import chd
import disc


BOOT = "SLUS_203.47"
EXPECTED = "d153e67a5456f2f8d225430aaa1d8e6ac9cfb59b3d923088c747075789cc6c52"


class ChdDisc(disc.Image):
    def __init__(self, path, reader):
        self.path = str(path)
        self.reader = reader
        self.layers = [disc.Layer(0, 0, self.pvd(16))]

    def read(self, sector, count):
        return self.reader.read_sectors(sector, count)


def read_boot(image):
    entry = image.find(BOOT)
    if not entry:
        raise ValueError(f"{BOOT} is missing. Use the supported North American disc.")
    _, _, sector, size = entry
    if not 0 < size <= 8 * 1024 * 1024:
        raise ValueError(f"{BOOT} has an unexpected size.")
    return image.read(sector, (size + disc.SECTOR - 1) // disc.SECTOR)[:size]


def main(source, output):
    suffix = source.suffix.lower()
    if suffix == ".chd":
        reader = chd.ChdImage(str(source))
        try:
            binary = read_boot(ChdDisc(source, reader))
        finally:
            reader.close()
    elif suffix == ".iso":
        image = disc.Image(str(source))
        with image.file:
            binary = read_boot(image)
    else:
        if source.stat().st_size > 8 * 1024 * 1024:
            raise ValueError("Choose a CHD, ISO, or the verified SLUS_203.47 boot executable.")
        binary = source.read_bytes()

    if hashlib.sha256(binary).hexdigest() != EXPECTED:
        raise ValueError(f"Expected the North American {BOOT} revision documented in the README.")
    output.write_bytes(binary)


if __name__ == "__main__":
    try:
        main(Path(sys.argv[1]), Path(sys.argv[2]))
    except (OSError, ValueError, chd.ChdError) as error:
        sys.exit(f"Shadow Hearts owner build: {error}")
