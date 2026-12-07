#!/usr/bin/env python3
"""Build the offline Russian stress asset used by RuVoice Legacy.

Output:
  app/src/main/assets/stress_ru.bin   "RVST" + uint32 count + lines "word\\tstress_idx\\tyo_idx\\n"
                                      (UTF-8, sorted by word)

Data sources (all permissively licensed):
  * RUAccent accent dictionary  (MIT)  https://huggingface.co/ruaccent/accentuator
      dictionary/accents.json.gz, accents_nn.json.gz, yo_words.json.gz, yo_homographs.json.gz
  * OpenSubtitles frequency list (MIT)  https://github.com/hermitdave/FrequencyWords
      content/2018/ru/ru_full.txt
  * Optional literary corpus (plain UTF-8 text) used to rank words that a book
    reader actually meets.  It is only used for ranking; no corpus text is shipped.
  * Optional previous silero-stress based stress_ru.bin, merged as a fallback
    for words missing from RUAccent (MIT) https://github.com/snakers4/silero-stress

Configuration through environment variables:
  RV_STRESS_RUACCENT_DIR  directory with the RUAccent *.json.gz files
  RV_STRESS_FREQ_FILE     ru_full.txt frequency list
  RV_STRESS_LIT_CORPUS    optional literary corpus text file
  RV_STRESS_SILERO_BIN    optional old stress_ru.bin to merge extras from
  RV_STRESS_MAX_WORDS     hard cap of dictionary entries (default 600000)
  RV_STRESS_SUB_QUOTA     entries taken from the speech frequency list (default 350000)
  RV_STRESS_LIT_QUOTA     entries taken from the literary corpus (default 350000)
  RV_STRESS_OUT          output stress_ru.bin path (default app/src/main/assets/stress_ru.bin)
"""
import gzip
import json
import os
import re
import struct
from collections import Counter

PROJ = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(PROJ, "app", "src", "main", "assets")

RUACCENT_DIR = os.environ.get("RV_STRESS_RUACCENT_DIR", "")
FREQ_FILE = os.environ.get("RV_STRESS_FREQ_FILE", "")
LIT_CORPUS = os.environ.get("RV_STRESS_LIT_CORPUS", "")
SILERO_BIN = os.environ.get("RV_STRESS_SILERO_BIN", "")
MAX_WORDS = int(os.environ.get("RV_STRESS_MAX_WORDS", "600000"))
SUB_QUOTA = int(os.environ.get("RV_STRESS_SUB_QUOTA", "350000"))
LIT_QUOTA = int(os.environ.get("RV_STRESS_LIT_QUOTA", "350000"))
OUT = os.environ.get("RV_STRESS_OUT", os.path.join(ASSETS, "stress_ru.bin"))

CYR = re.compile(r"^[а-я]+$")


def norm(word):
    """Dictionary keys are stored in the 'е' spelling; ё is restored at runtime."""
    return word.lower().replace("ё", "е")


def parse_stressed(stressed):
    """'з+амок' -> (stress_index=1). Returns -1 when there is no marker."""
    i = stressed.find("+")
    return i


def read_freq_ranks(path):
    ranks = {}
    if not path:
        return ranks
    with open(path, encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split(" ")
            if len(parts) != 2:
                continue
            w = norm(parts[0])
            if len(w) > 1 and CYR.match(w) and w not in ranks:
                ranks[w] = len(ranks)
    return ranks


def read_lit_ranks(path):
    if not path:
        return {}
    text = open(path, encoding="utf-8", errors="ignore").read().lower()
    counter = Counter(w for w in re.findall(r"[а-яё]+", text) if len(w) > 1)
    ranks = {}
    for w, _ in counter.most_common():
        n = norm(w)
        if n not in ranks and CYR.match(n):
            ranks[n] = len(ranks)
    return ranks


def load_ruaccent(directory):
    accents, accents_nn, yo_words, yo_homographs = {}, {}, {}, {}
    if not directory:
        return accents, accents_nn, yo_words, yo_homographs
    with gzip.open(os.path.join(directory, "accents.json.gz"), "rt", encoding="utf-8") as f:
        accents = json.load(f)
    # Index the accent dictionary by the 'е' spelling: books normally omit ё.
    # When both "все" and "всё" exist, the plain 'е' entry wins.
    accents_norm = {}
    for key, stressed in accents.items():
        nk = norm(key)
        stress = parse_stressed(stressed)
        if stress < 0:
            continue
        yo = key.find("ё")
        if yo != stress:
            yo = -1
        prev = accents_norm.get(nk)
        if prev is None or (prev[1] < 0 and yo >= 0 and key.find("ё") < 0):
            accents_norm[nk] = (stress, yo)
    accents = accents_norm
    p = os.path.join(directory, "accents_nn.json.gz")
    if os.path.exists(p):
        with gzip.open(p, "rt", encoding="utf-8") as f:
            accents_nn = json.load(f)
    p = os.path.join(directory, "yo_words.json.gz")
    if os.path.exists(p):
        with gzip.open(p, "rt", encoding="utf-8") as f:
            yo_words = {norm(k): v for k, v in json.load(f).items()}
    p = os.path.join(directory, "yo_homographs.json.gz")
    if os.path.exists(p):
        with gzip.open(p, "rt", encoding="utf-8") as f:
            yo_homographs = {norm(k): v for k, v in json.load(f).items()}
    return accents, accents_nn, yo_words, yo_homographs


def load_silero(path):
    entries = {}
    if not path or not os.path.exists(path):
        return entries
    data = open(path, "rb").read()
    if data[:4] != b"RVST":
        raise SystemExit("Not an RVST stress file: " + path)
    for line in data[8:].decode("utf-8").splitlines():
        if not line:
            continue
        parts = line.split("\t")
        if len(parts) != 3:
            continue
        w = norm(parts[0])
        if len(w) > 1 and CYR.match(w):
            entries[w] = (int(parts[1]), int(parts[2]))
    return entries


def resolve(word, accents, accents_nn, silero):
    """Returns (stress, yo) for a normalized word, or None."""
    r = accents.get(word)
    if r is not None:
        return r[0], -1
    stressed = accents_nn.get(word)
    if stressed is not None:
        stress = parse_stressed(stressed)
        if stress >= 0:
            return stress, -1
    if word in silero:
        return silero[word]
    return None


def yo_position(word, stress, yo_words, yo_homographs):
    """Restore ё only when it is unambiguous and carries the stress."""
    if word in yo_homographs:
        return -1
    stressed = yo_words.get(word)
    if not stressed:
        return -1
    yo = stressed.replace("+", "").find("ё")
    if yo >= 0 and yo == stress:
        return yo
    return -1


def main():
    accents, accents_nn, yo_words, yo_homographs = load_ruaccent(RUACCENT_DIR)
    silero = load_silero(SILERO_BIN)
    sub_ranks = read_freq_ranks(FREQ_FILE)
    lit_ranks = read_lit_ranks(LIT_CORPUS)

    yo_homographs = set(yo_homographs)
    chosen = []

    def add_from(ranks, quota):
        n = 0
        for w in sorted(ranks, key=ranks.get):
            if n >= quota:
                break
            if w in chosen_set:
                continue
            r = resolve(w, accents, accents_nn, silero)
            if r is None:
                continue
            chosen.append((w, r))
            chosen_set.add(w)
            n += 1

    chosen_set = set()
    add_from(sub_ranks, SUB_QUOTA)
    add_from(lit_ranks, LIT_QUOTA)

    # Fill the remaining budget with the best rank from either list.
    if len(chosen) < MAX_WORDS:
        rest = {}
        for w, r in sub_ranks.items():
            rest[w] = r
        for w, r in lit_ranks.items():
            if w not in rest or r < rest[w]:
                rest[w] = r
        add_from(rest, MAX_WORDS - len(chosen))

    # Merge silero-stress entries (curated exceptions) missing from the result.
    for w, (stress, yo) in silero.items():
        if len(chosen) >= MAX_WORDS:
            break
        if w in chosen_set:
            continue
        chosen.append((w, (stress, yo)))
        chosen_set.add(w)

    entries = {}
    for w, (stress, _) in chosen:
        entries[w] = (stress, yo_position(w, stress, yo_words, yo_homographs))

    lines = []
    for w in sorted(entries):
        stress, yo = entries[w]
        lines.append("%s\t%d\t%d\n" % (w, stress, yo))
    payload = "".join(lines).encode("utf-8")

    out = OUT
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "wb") as f:
        f.write(b"RVST")
        f.write(struct.pack("<I", len(entries)))
        f.write(payload)

    print("Wrote %s: %d entries, %d bytes" % (out, len(entries), os.path.getsize(out)))


if __name__ == "__main__":
    main()
