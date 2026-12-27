# `:vision`

**Tipo:** KMP (`commonMain` + `androidMain` + `jvm` para testes do comum) · **Pacote:** `io.github.takeshinishikawa.comunicador.vision`

## Responsabilidade
Câmera frontal + MediaPipe Face Landmarker + extração de características + desempenho adaptativo. Único módulo que vê quadros e landmarks
(única saída de pontos: `LabFacePoints`, abaixo).

## API pública (L03)
- `CameraFeatureSource` (androidMain): implementa `FeatureSource`; também `perf: StateFlow<PerfState>` (fps, p50/p95
  de inferência), `stats: StateFlow<PipelineStats>` (em voo, descartes, fora de ordem, erros, tamanho/rotação do quadro),
  os dois atualizados **por tempo** (a cada 500 ms, com ou sem resultados; sem resultado há > 1 s o fps cai a 0),
  `cameraStatus: StateFlow<CameraStatus>` (do `CameraState` do CameraX: aberta, em uso por outro app, desativada,
  indisponível, erro) e `previewView: View` (só exibição). O Landmarker é criado no executor do pipeline (nunca na
  thread principal). `DEFAULT_CONFIG` = 640×480, 30 fps, CPU, blendshapes. `LITE_CONFIG` (TK-039,
  modo leve do lab) = 320×240, teto 15 fps, CPU, blendshapes (`cpuThreads = 1` não aplicado: o MediaPipe Tasks não
  expõe threads). `var config`: lida ao começar cada coleta; para trocar, mude e colete de novo — a nova coleta espera
  a anterior desligar câmera e Landmarker por completo.
- `suspend fun pipelineWindow(reset = true): PipelineWindow` (TK-039/041/045): janela desde o início da coleta ou da
  última leitura com `reset` — resultados, fps, fração com rosto e p50/p95/média/máx **por etapa**: câmera (carimbo do
  sensor → analisador; base `elapsedRealtime` se a câmera declara `SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME`; senão a plausível entre ela e
  `uptime`, `SensorTimeBase`), conversão
  (porteiro + RGBA → `Bitmap`), inferência e extração. Lida no executor do pipeline. O que vem depois (fila até o
  consumidor, estimador, desenho) é medido por quem consome.
- `PipelineWindow`, `StageStats`, `SensorTimeBase`, `LatencyHistogram` (commonMain, `perf`): só números. O histograma
  (caixas de 0,25 ms até 1 s + estouro, percentil = borda superior da caixa) serve janelas longas sem guardar amostras.
- `PipelineStats` e `CameraStatus` (commonMain): só números/rótulos.
- `DeviceProbe.read(context)` (androidMain) → `DeviceSpecs` (commonMain) com `provisionalTier` (`DeviceTier`).
- `lab/LabFacePoints` (commonMain) e `CameraFeatureSource.facePointsListener` (TK-229): **só para a gravação do Teste do olhar
  do `:lab:f0`** (exceção em `AGENTS.md` §1), atrás de `@LabFacePointsApi` (opt-in com erro). Cópia de 44 pontos (x, y), matriz,
  tamanho e rotação de todo quadro extraído, com ou sem rosto; chega no executor do pipeline antes do `FaceFeatures` do mesmo
  `tsNanos`, com o quadro já liberado. Nulo (padrão) = nenhuma cópia. Exceção do ouvinte é engolida; ouvinte lento atrasa os
  quadros. Malha sem íris: os 10 pontos da íris saem `NaN`. Os 44 bastam para o `FaceFeatureExtractor` dar os mesmos números,
  menos blendshapes: índice novo no extrator exige rever a lista. `scripts/check-face-points` barra o uso fora daqui e do Lab.
- Previstos: `AdaptiveController`, política térmica, `ThermalMonitor`.

## Internos (nunca públicos)
- `camera/FrameGate` (common): 1 quadro em voo, teto de fps (prazo de `1000/fps` ms por quadro admitido, folga de 1/4
  de intervalo para jitter, crédito máximo de 1 intervalo; média nunca passa do alvo), liberação por prazo
  (1 s), descarte de resultado fora de ordem. `camera/FrontCamera` (android): CameraX, `KEEP_ONLY_LATEST`, RGBA_8888.
  `setTargetRotation` explícito (análise e pré-visualização) com a rotação do display ao ligar, atualizado por
  `DisplayListener` enquanto ligada (inclui 90° ↔ 270°): o `rotationDegrees` do quadro acompanha retrato e paisagem.
- `landmarks/LandmarkFrame` (common, `internal`): representação neutra (arrays reaproveitados) + índices nomeados `FaceMesh`.
  Coordenadas normalizadas pelo quadro de **entrada não girado** (`imageWidth/Height` = bitmap entregue ao MediaPipe) +
  `rotationDegrees` do quadro.
- `landmarker/FaceLandmarkerEngine` (android): MediaPipe `LIVE_STREAM`, 1 rosto, rotação por `ImageProcessingOptions`;
  GPU só se pedido, com *fallback* CPU. Modelo `face_landmarker.task` vem como asset do app (tarefa Gradle do app com
  SHA-256; ver `lab/f0/build.gradle.kts`).
- `features/FaceFeatureExtractor` (common): íris anatômica (sinal independe da rotação; supõe quadro **não
  espelhado**, como o `ImageAnalysis` entrega), abertura, pose da matriz (yaw > 0 = direita do usuário, pitch > 0 =
  cima, roll > 0 = horário do ponto de vista do usuário, roll compensado pela rotação do quadro), `irisDiameterPx`,
  posição do rosto na imagem em pé (`faceX`/`faceY`, frações do lado menor do quadro), flags. Pendentes: `faceLuma` (`NaN`, TODO) e **confirmar no aparelho** os sinais da pose (derivados e testados com
  matrizes sintéticas).
- `perf/PerfMeter`, `source/conflatedFeatureFlow` (common).

**Rede e telemetria:** o MediaPipe traz a telemetria do Google (`com.google.android.datatransport` + `com.google.firebase`),
que declara `INTERNET` e `ACCESS_NETWORK_STATE`. `build.gradle.kts` exclui as duas, e todo app que usar o módulo herda a
exclusão. O MediaPipe ainda chama essas classes ao criar o Landmarker (sem elas, `NoClassDefFoundError` no aparelho): no
lugar há substitutos vazios em `src/androidMain/kotlin/com/google/android/datatransport`, que descartam tudo.
`TelemetryStubsTest` (só no alvo Android, na CI) roda o cliente real do MediaPipe contra eles; `scripts/check-licenses`
reprova se a biblioteca voltar. O manifesto de `:vision` (`src/androidMain/AndroidManifest.xml`) continua removendo as duas
permissões com `tools:node="remove"` (o `media3-common`, trazido pelo CameraX, também declara `ACCESS_NETWORK_STATE`), e
todo app que usar o módulo herda a remoção (o `:lab:f0` não repete, para a CI provar a herança; `scripts/check-permissions`
barra se faltar).

## Regras
- **Quadros e landmarks só em RAM**, nunca gravados; landmarks `internal`, menos a cópia `LabFacePoints`; `MPImage`/`ImageProxy`/`NormalizedLandmark` fora da API pública.
- 1 quadro em processamento; resolução não cai sozinha durante a sessão; zero alocação por quadro (sem `facePointsListener`).
- `androidMain` só com CameraX/MediaPipe. Código copiado do Gameface mantém cabeçalho Apache-2.0.

## Threads
Análise do quadro, extração e medição em `limitedParallelism(1)` (o mesmo executor serve ao CameraX); o ouvinte do
MediaPipe só copia landmarks e agenda a extração; o quadro só é liberado depois da extração e da cópia para o Lab, se houver (ninguém sobrescreve o
`LandmarkFrame` no meio da leitura). Saída em `Channel.CONFLATED`.

## Como testar
`./gradlew :vision:allTests` (testes do comum na JVM: porteiro, extrator com landmarks sintéticos, medidor, fluxo
conflado, faixa provisória). Medidas de aparelho pelo `:lab:f0`.
