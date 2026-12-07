#!/usr/bin/env python3
"""Build compact offline Russian stress & homograph asset from MIT-licensed silero-stress.

Outputs:
  app/src/main/assets/stress_ru.bin      (compact sorted UTF-8 dictionary: word\\tstress_idx\\tyo_idx)
  app/src/main/assets/homographs_ru.json (homodict + yohomodict metadata)
"""
import json
import os
import struct
from silero_stress import load_accentor

PROJ = "/home/tshatmatis/.gemini/antigravity/scratch/RuVoiceLegacy"
ASSETS = os.path.join(PROJ, "app", "src", "main", "assets")
os.makedirs(ASSETS, exist_ok=True)


def main():
    acc = load_accentor("ru")
    exceptions = acc.accentor.exceptions  # dict: word -> (stress_pos, yo_pos)
    homodict = acc.homosolver.homodict
    yohomodict = acc.homosolver.yohomodict

    # Sort exceptions lexicographically by UTF-8 bytes for binary search or fast HashMap load
    items = sorted(exceptions.items(), key=lambda kv: kv[0])
    bin_path = os.path.join(ASSETS, "stress_ru.bin")
    # Format: magic "RVST" (4B), uint32 count, followed by lines "word\tstress\tyo\n"
    # Wait: simple UTF-8 newline-delimited inside a compact header is fast (~15ms on API 16) and debuggable,
    # OR binary record table. Let's write binary header + UTF-8 table so Java parses in one pass!
    lines = []
    for word, pair in items:
        s_pos, yo_pos = int(pair[0]), int(pair[1])
        lines.append(f"{word}\t{s_pos}\t{yo_pos}\n")
    payload = "".join(lines).encode("utf-8")
    with open(bin_path, "wb") as f:
        f.write(b"RVST")
        f.write(struct.pack("<I", len(items)))
        f.write(payload)

    homo_path = os.path.join(ASSETS, "homographs_ru.json")
    with open(homo_path, "w", encoding="utf-8") as f:
        json.dump(
            {
                "source": "silero-stress (MIT)",
                "homodict_count": len(homodict),
                "yohomodict_count": len(yohomodict),
                "homodict": homodict,
                "yohomodict": yohomodict,
            },
            f,
            ensure_ascii=False,
        )

    print(f"Wrote {bin_path}: {len(items)} entries, {os.path.getsize(bin_path)} bytes")
    print(f"Wrote {homo_path}: {len(homodict)} homographs, {os.path.getsize(homo_path)} bytes")


if __name__ == "__main__":
    main()
