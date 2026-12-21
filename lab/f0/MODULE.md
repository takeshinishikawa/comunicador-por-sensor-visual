# `:lab:f0`

**Tipo:** app Android (nunca publicado) · **Pacote:** `io.github.takeshinishikawa.comunicador.lab.f0`

## Responsabilidade
Bancada da Fase 0: prova técnica no aparelho (fps, p95, RAM, térmica, 1ª sílaba, acerto de direção) usando
`:vision`, `:gaze`, `:g2p` e `:voice`.

Hoje (L03, TK-028 recortado): uma tela ao vivo — pede a câmera (explica, trata negação e "não perguntar de
novo" com atalho para as configurações), mostra a pré-visualização frontal e um painel com fps, latência de inferência
p50/p95, rosto sim/não, contadores do pipeline (em voo, descartes, fora de ordem, erros), íris/abertura/pose, direção
**provisória sem calibração** e a ficha do aparelho (TK-038). Tela sempre ligada (`keepScreenOn`, sem permissão);
retrato fixo. Interruptor **Modo leve** (TK-039, ver abaixo). Fica para depois: menu de experimentos, `AggregateCsvExporter`, `GRAVADOR_FFS = false`.

## Modo leve (TK-039)
Interruptor na tela ao vivo: "Modo leve (simula aparelho de entrada — não substitui teste real)". O dono só tem
aparelhos médios/topo; o modo leve **aproxima** um aparelho de entrada, não o substitui (CPU, RAM, térmica, ISP e
câmera de um aparelho de entrada real continuam diferentes).
- Ligado → `CameraFeatureSource.LITE_CONFIG`: análise pedida em 320×240 (a câmera entrega a menor resolução suportada
  ≥ isso, ou a mais próxima), teto de 15 fps (quadros acima do teto descartados pelo porteiro antes da inferência),
  delegado CPU, blendshapes ligados (a direção provisória depende deles).
- `cpuThreads = 1` fica registrado na configuração, mas **não é aplicado**: o MediaPipe Tasks (Android) não expõe o
  número de threads. A câmera continua entregando no fps dela (o descarte é depois da conversão RGBA do CameraX).
- O painel mostra o modo, a resolução pedida e a **recebida** (quadro real, antes da rotação), o fps alvo/teto e o
  delegado efetivo.
- **Íris pequena no modo leve:** em 320×240 a íris costuma medir **menos de 6 px** de diâmetro (`irisDiameterPx`) na
  distância de uso, e o extrator marca `IRIS_UNRELIABLE` (limite `minIrisDiameterPx = 6`). É esperado: a direção
  provisória fica mais instável e o painel mostra `flags` com esse bit. Anote o diâmetro medido junto com fps/p95;
  aparelho de entrada real a 320×240 terá o mesmo limite.
- Trocar o modo cancela a coleta; a nova só liga câmera e Landmarker depois que a anterior desligou por completo
  (nunca dois Landmarkers nem dois quadros em voo). Desligado = configuração padrão de sempre (640×480, 30 fps, CPU).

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
`./gradlew :lab:f0:assembleDebug` e `scripts/check-permissions`. No aparelho: abrir o lab, anotar fps e p50/p95 no modo padrão por
~1 min; ligar o modo leve e conferir no painel `modo LEVE`, `recebido` perto de 320×240, `alvo/teto 15 fps`, fps medido
≤ 15 e descartes por taxa subindo; desligar e conferir que volta a 640×480/30 fps sem erro nem "em voo" preso em 1. A CI publica o APK como artefato `lab-f0-debug-apk`
(14 dias).
