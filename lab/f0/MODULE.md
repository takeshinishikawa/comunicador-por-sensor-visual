# `:lab:f0`

**Tipo:** app Android (nunca publicado) · **Pacote:** `io.github.takeshinishikawa.comunicador.lab.f0`

## Responsabilidade
Bancada da Fase 0: prova técnica no aparelho (fps, p95, RAM, térmica, 1ª sílaba, acerto de direção) usando
`:vision`, `:gaze`, `:g2p` e `:voice`. Hoje é uma Activity Compose vazia.

## API pública prevista
Nenhuma (app final). Telas de painel de medição nos próximos lotes.

## Regras
- Permissões: só `CAMERA` e `VIBRATE` (checado no manifesto mesclado por `scripts/check-permissions`).
- minSdk 26; ABIs `arm64-v8a` e `armeabi-v7a`. O release do app nunca depende de `:lab:*`.
- Sem gravação de quadros/landmarks; séries reais só pela exceção de laboratório da arquitetura.

## Como testar
`./gradlew :lab:f0:assembleDebug` e `scripts/check-permissions`.
