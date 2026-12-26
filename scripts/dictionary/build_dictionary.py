#!/usr/bin/env python3
"""Gera communication/data/palavras_pt_br.tsv e pares_pt_br.tsv (dicionário do teclado, só português do Brasil).

Corpus: frases do Common Voice (Mozilla), server/data/pt/sentence-collector.txt, CC0, no commit e SHA-256 abaixo.
O resto (complemento, frases do dia a dia, formas europeias, grafias antigas, palavras sensíveis) foi escrito para este projeto (MIT).
Só biblioteca padrão; saída determinística. Uso: build_dictionary.py [--corpus arquivo já baixado] [--check]
"""
import argparse
import collections
import hashlib
import pathlib
import re
import sys
import urllib.request

COMMIT = "fc0a33a13a06138ba1b2e065160968364551a465"
URL = f"https://raw.githubusercontent.com/common-voice/common-voice/{COMMIT}/server/data/pt/sentence-collector.txt"
SHA256 = "bdabc8258ab0955aada07f75f31fae9fad8b1ca5d40899b92074610bb5aed13d"

HERE = pathlib.Path(__file__).resolve().parent
OUT = HERE.parent.parent / "communication" / "data"
TESTS = HERE.parent.parent / "communication" / "testdata"

MAX_WORDS = 5_000  # RF-21: 3.000 a 5.000
MIN_COUNT = 6
MAX_NEXT = 12  # próximas palavras guardadas por palavra
MIN_PAIR = 3
TIER_WEIGHT = {3: 300, 2: 100, 1: 15}  # quanto o complemento soma à contagem do corpus
PHRASE_PAIR, PHRASE_WORD = 10, 3  # peso de cada frase do dia a dia nos pares e nas palavras
CONVERSATION_WEIGHT = 2  # frase com "eu", "você", "me"… pesa mais que texto de enciclopédia
START = "^"

LETTER = "A-Za-zÀ-ÖØ-öø-ÿ"
WORD = re.compile(f"[{LETTER}]+(?:-[{LETTER}]+)*")
ONE_LETTER = set("aeoéà")
CONVERSATION = set("eu você vocês me meu minha meus minhas estou quero tenho preciso posso vou sou gosto acho fui nós nosso nossa comigo seu sua".split())
# Legenda de foto ("Um homem de camisa azul andando"): muito comum no corpus e nada parecido com conversa.
CAPTION = re.compile(
    r"(um|uma|dois|duas|três|quatro|vários|várias|alguns|algumas|pessoas|homem|homens|mulher|mulheres|crianças|menino|menina|grupo)\b"
    r".*\b(\w+ndo|sentad\w+|camis\w+|vestid\w+)\b"
)


def lines(name, folder=HERE):
    text = (folder / name).read_text(encoding="utf-8")
    return [line.strip() for line in text.splitlines() if line.strip() and not line.startswith("#")]


def words_of(sentence):
    return WORD.findall(sentence.lower())


def corpus(path):
    data = pathlib.Path(path).read_bytes() if path else urllib.request.urlopen(URL, timeout=120).read()
    if hashlib.sha256(data).hexdigest() != SHA256:
        sys.exit("corpus com SHA-256 inesperado")
    return sorted({line.strip() for line in data.decode("utf-8").splitlines() if line.strip()})


def modern_spelling():
    """Função que troca, numa frase, as grafias de grafia.txt pelas de hoje, sem perder a maiúscula inicial."""
    new = dict(line.split(maxsplit=1) for line in lines("grafia.txt"))

    def swap(match):
        word = match.group()
        today = new.get(word.lower())
        if today is None:
            return word
        return today[0].upper() + today[1:] if word[0].isupper() else today

    return lambda sentence: WORD.sub(swap, sentence)


def complement():
    tiers, tier = {}, 0
    for line in lines("complemento.txt"):
        if re.fullmatch(r"\[\d\]", line):
            tier = int(line[1])
        else:
            for word in line.split():
                tiers.setdefault(word, tier)
    return tiers


def build(path):
    european = {w for line in lines("europeu.txt") for w in line.lower().split()}
    sensitive = {w for line in lines("sensiveis.txt") for w in line.split()}
    ours = complement()
    phrases = [words_of(line) for line in lines("frases_dia_a_dia.txt")]
    # As frases de teste medem o teclado: se entrassem aqui, a medida seria falsa.
    tests = {tuple(words_of(line)) for line in lines("frases_teste.txt", TESTS)}
    leaked = [p for p in phrases if tuple(p) in tests]
    if leaked:
        sys.exit(f"{len(leaked)} frases do dia a dia repetem as de teste: " + "; ".join(" ".join(p) for p in leaked))

    count, inside, capital = collections.Counter(), collections.Counter(), collections.Counter()
    pairs = collections.defaultdict(collections.Counter)
    for sentence in map(modern_spelling(), corpus(path)):
        tokens = words_of(sentence)
        if european.intersection(tokens):
            continue
        for match in WORD.finditer(sentence):
            if match.start() > 0:
                inside[match.group().lower()] += 1
                capital[match.group().lower()] += match.group()[0].isupper()
        if CAPTION.match(sentence.lower()):
            continue
        weight = CONVERSATION_WEIGHT if CONVERSATION.intersection(tokens) else 1
        previous = START
        for token in tokens:
            count[token] += weight
            pairs[previous][token] += weight
            previous = token

    keep = set(ours)
    for word, tier in ours.items():
        count[word] += TIER_WEIGHT[tier]
    for phrase in phrases:
        previous = START
        keep.update(phrase)
        for token in phrase:
            count[token] += PHRASE_WORD
            pairs[previous][token] += PHRASE_PAIR
            previous = token

    def is_name(word):
        """Quase sempre com maiúscula no meio da frase: nome de pessoa ou lugar."""
        return inside[word] and capital[word] / inside[word] >= 0.6

    def allowed(word):
        if word in european or word in sensitive or (len(word) == 1 and word not in ONE_LETTER):
            return False
        return word in keep or (count[word] >= MIN_COUNT and not is_name(word))

    ranked = sorted((w for w in count if allowed(w)), key=lambda w: (-count[w], w))
    extra = len(ranked) - MAX_WORDS
    if extra > 0:  # sai o mais raro do corpus, nunca o que é nosso
        rare = [w for w in reversed(ranked) if w not in keep][:extra]
        ranked = [w for w in ranked if w not in set(rare)]
    vocabulary = set(ranked)

    word_rows = [f"{w}\t{count[w]}" for w in ranked] + [f"{w}\t{max(count[w], MIN_COUNT)}\ts" for w in sorted(sensitive)]
    pair_rows = []
    for previous in [START] + ranked:
        following = pairs.get(previous)
        if not following:
            continue
        top = sorted((w for w in following if w in vocabulary and following[w] >= MIN_PAIR), key=lambda w: (-following[w], w))[:MAX_NEXT]
        if top:
            pair_rows.append(f"{previous}\t{sum(following.values())}\t" + " ".join(f"{w}:{following[w]}" for w in top))
    return {"palavras_pt_br.tsv": word_rows, "pares_pt_br.tsv": pair_rows}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--corpus")
    parser.add_argument("--check", action="store_true", help="só confere se os arquivos versionados são os que este script gera")
    args = parser.parse_args()
    for name, rows in build(args.corpus).items():
        text = "\n".join(rows) + "\n"
        target = OUT / name
        if args.check:
            if not target.is_file() or target.read_text(encoding="utf-8") != text:
                sys.exit(f"{name} não é o que o script gera")
        else:
            OUT.mkdir(parents=True, exist_ok=True)
            target.write_text(text, encoding="utf-8")
        print(name, len(rows), "linhas")


if __name__ == "__main__":
    main()
