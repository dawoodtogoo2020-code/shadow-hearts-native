"""Enable the port's optional Hor+ camera in code generated on the owner's machine."""

from pathlib import Path
import sys

LOAD = "static_cast<std::int32_t>(ps2::g_aspect_hor_plus_bits.load(std::memory_order_relaxed))"

for name, line, reg in (("unit_0020.cpp", 3032, 2), ("unit_0023.cpp", 2135, 4)):
    path = Path(sys.argv[1]) / name
    lines = path.read_text().splitlines(keepends=True)
    before = f"    c.r[{reg}].sd[0] = static_cast<std::int32_t>(0x3F800000u);\n"
    after = f"    c.r[{reg}].sd[0] = {LOAD};\n"
    if lines[line - 1] == after:
        continue
    if lines[line - 1] != before or lines[line] != f"    c.f[13] = c.r[{reg}].w[0];\n":
        sys.exit("Unexpected recompilation output around the optional Hor+ camera.")
    lines[line - 1] = after
    path.write_text("".join(lines))
