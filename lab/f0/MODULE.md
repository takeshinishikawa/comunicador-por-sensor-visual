# `:lab:f0`

**Tipo:** app Android (nunca publicado) · **Pacote:** `io.github.takeshinishikawa.comunicador.lab.f0`

## Responsabilidade
Bancada da Fase 0: prova técnica no aparelho (fps, p95, RAM, térmica, 1ª sílaba, acerto de direção) usando
`:vision`, `:gaze`, `:g2p` e `:voice`.

Hoje (L03, TK-028 recortado): uma tela ao vivo — pede a câmera (explica, trata negação e "não perguntar de
novo" com atalho para as configurações), mostra a pré-visualização frontal e um painel com fps, latência de inferência
p50/p95, rosto sim/não, contadores do pipeline (em voo, descartes, fora de ordem, erros), íris/abertura/pose, direção
**provisória sem calibração** e a ficha do aparelho (TK-038). Tela sempre ligada (`keepScreenOn`, sem permissão);
retrato fixo. Fica para depois: menu de experimentos, `AggregateCsvExporter`, `GRAVADOR_FFS = false`.

## API pública prevista
Nenhuma (app final). Telas de painel de medição nos próximos lotes.

## Regras
- Permissões: só `CAMERA` e `VIBRATE` (checado no manifesto mesclado por `scripts/check-permissions`).
- minSdk 26; ABIs `arm64-v8a` e `armeabi-v7a`. O release do app nunca depende de `:lab:*`.
- Sem gravação de quadros/landmarks; séries reais só pela exceção de laboratório da arquitetura.

## Modelo
`face_landmarker.task` (MediaPipe, float16 v1, Apache-2.0) é baixado **no build** pela tarefa
`downloadFaceLandmarkerModel` (URL versionada + SHA-256 conferido), entra como asset gerado sem compressão
(`noCompress += "task"`) e nunca vai para o git (`.gitignore`). O app nunca baixa nada.

## Como testar
`./gradlew :lab:f0:assembleDebug` e `scripts/check-permissions`. A CI publica o APK como artefato `lab-f0-debug-apk`
(14 dias).
