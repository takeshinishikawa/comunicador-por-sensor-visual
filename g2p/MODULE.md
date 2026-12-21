# `:g2p`

**Tipo:** KMP, só `commonMain` (alvo `jvm()`) · **Pacote:** `io.github.takeshinishikawa.comunicador.g2p`

## Responsabilidade
Grafema→fonema PT-BR: regras + léxico de exceções + "como se fala" + siglas, gerando IDs de fonema do Piper.

## API pública prevista
- `G2p` (texto → sequência de fonemas/IDs Piper).
- Leitor do léxico (via `kotlinx-io`).

## Regras
- Depende só de `:core`. Nada de `java.*`.
- **Não** usar espeak-ng para gerar léxico nem no binário (GPL); só como oráculo fora do repositório.

## Como testar
`./gradlew :g2p:allTests`. Tabela versionada de palavras e frases padrão comparadas por igualdade de fonemas.
