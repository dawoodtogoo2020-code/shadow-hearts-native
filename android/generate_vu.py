#!/usr/bin/env python3
"""Create private VU snapshots from offsets in a verified user-owned ELF.

Usage: python3 generate_vu.py /path/to/SLUS_203.47 /path/to/new-output-dir
Requires vu-recipe.json beside this script. Generated files contain game-derived
code and must remain private. The recipe does not contain instruction bytes.
"""
import hashlib, json, pathlib, sys

def digest(data): return hashlib.sha256(data).hexdigest()

def main():
    if len(sys.argv)!=3: raise SystemExit(__doc__)
    elf=pathlib.Path(sys.argv[1]).read_bytes()
    recipe=json.loads(pathlib.Path(__file__).with_name('vu-recipe.json').read_text())
    if digest(elf)!=recipe['elf_sha256']:
        raise SystemExit('The ELF does not match the supported owner disc revision; no files were generated.')
    result=[]
    for entry in recipe['programs']:
        unit=entry['unit']; size=4096 if unit==0 else 16384 if unit==1 else 0
        address=entry['entry']; key=entry['key']
        if not size or address>=size or address%8 or len(key)!=16 or any(c not in '0123456789ABCDEF' for c in key):
            raise SystemExit('Invalid recipe entry')
        data=bytearray(size); occupied=bytearray(size)
        for dst,src,n in entry['pieces']:
            if n<8 or min(dst,src)<0 or dst+n>size or src+n>len(elf) or any(occupied[dst:dst+n]):
                raise SystemExit('Invalid or overlapping recipe span')
            data[dst:dst+n]=elf[src:src+n]; occupied[dst:dst+n]=b'\1'*n
        if digest(data)!=entry['sha256']: raise SystemExit('Reconstructed program verification failed')
        result.append((unit,f'{key}_{address:04X}.bin',data))
    output=pathlib.Path(sys.argv[2])
    if output.exists(): raise SystemExit('Output path already exists; choose a new empty path.')
    for unit,name,data in result:
        folder=output/f'vu{unit}'; folder.mkdir(parents=True,exist_ok=True)
        (folder/name).write_bytes(data)
    print(f'Created and verified {len(result)} private VU snapshots in {output}.')
    print('These files contain game-derived code. Do not share or publish them.')

if __name__=='__main__': main()
