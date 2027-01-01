# `:lab:f0`

**Tipo:** app Android (nunca publicado; sem API pública) · **Pacote:** `io.github.takeshinishikawa.comunicador.lab.f0`

## Responsabilidade
Bancada da Fase 0: prova técnica no aparelho (fps, p95, RAM, térmica, 1ª sílaba, acerto de direção) usando `:vision`,
`:gaze`, `:g2p` e `:voice`. A lógica de cada teste mora em `:gaze` (testada na JVM); aqui ficam tela, voz, bipes, câmera e
exportação. Fica para depois: menu de experimentos. **Não há gravador de `.ffs`**; só o teste do olhar grava série, por escolha (abaixo).

## Por onde começar
| Tela | Arquivos | Usa |
| :--- | :--- | :--- |
| Ao vivo: câmera, painel, calibração, modo leve, resolução; hospeda todas as outras, menos a de voz | `MainActivity`, `LiveScreen` (`LabMode`), `LabResolution`, `CalibrationStore`, `TargetOverlay` | `CameraFeatureSource` |
| Teste guiado retrato × paisagem (roteiro principal da F0) | `GuidedTestScreen`, `GuideVoice` | `GuidedOrientationProtocol` |
| Teste de movimento (TK-221): mesma sessão e tela do guiado, com outras falas e outro resumo | `MovementTestScreen`, `GuidedTestScreen` | `GuidedOrientationProtocol` com `MovementPlan` |
| Teste do olhar, só retrato (TK-228; molde e guia, TK-232; setas por voz e posição, TK-235), no lugar do teste da grade | `LookTestScreen`, `LookRecordings`, `GuideVoice` | `LookTestRecorder` (envolve o `LookTestProtocol`), `LookSummary` |
| Teste de piscada (TK-036) | `BlinkTestScreen` | `LongBlinkTrial` |
| Piscadas rápidas por voz (TK-243), escolha dentro do Teste de piscada; exige calibração | `RapidBlinkScreen`, `GuideVoice` | `RapidBlinkProtocol`, `RapidBlinkSummary` |
| Benchmark de 5 configurações (TK-039) | `BenchmarkScreen`, `CameraControl` | `pipelineWindow` de `:vision` |
| Sessão longa, 1 linha por minuto (TK-041) | `LongSessionScreen`, `LongSession` | idem |
| Latência por etapa e ponta a ponta (TK-045) | `LatencyScreen` | idem |
| Voz (TK-051), com ícone próprio "Lab F0 · Voz" | `VoiceActivity`, `VoiceScreen`, `LabVoice`, `WavExporter` | `SpeechOrchestrator` |

CSV, bateria, PSS e térmica: `PerfExport`. Rotação: `DisplayRotation`.

## Invariantes
- **Uma câmera, um Landmarker.** Todas as telas de `LiveScreen` usam a mesma `CameraFeatureSource`; nunca crie outra. Trocar
  modo, resolução, rotação ou configuração do benchmark cancela a coleta, e a nova só liga depois que a anterior desligou por
  completo. A tela de voz é outra Activity, com fonte própria, ligada só pelo interruptor de carga.
- **Coleta só com o app em 1º plano** (`STARTED`). Giro, troca de modo ou segundo plano no meio de um teste: a calibração se perde
  (refaça), a piscada mostra o parcial, o benchmark diz "refaça". Nos roteiros guiados, segundo plano pausa e giro refaz a
  parte; o que cada um perde ao sair: [`gaze/AGENTS.md`](../../gaze/AGENTS.md).
- **Girar não recria a Activity** (`configChanges`, sem `screenOrientation`). A rotação vem de `DisplayListener`, que pega também
  90° ↔ 270°; a mudança de configuração não pega.
- **Calibração guardada por rotação** (0°, 90°, 180°, 270°), a mesma nos modos padrão e leve. Com lado `FRACO` não é salva
  direto: a pessoa decide. A do teste guiado nunca é salva.
- **Sem texto a ler durante a coleta guiada:** instrução por voz, resultado só no fim (o teste guiado tem bipe de acerto/erro; o
  do olhar, não). Fala que cai em texto + bipe na coleta pausa o roteiro.
- **Direção mostrada = variante principal:** blendshapes quando calibrados e presentes no quadro, senão só íris.
- **Compensação de movimento** (interruptor da tela ao vivo, ligada ao abrir): vale para a direção mostrada ali e na latência;
  nunca para os testes guiado e do olhar. O de movimento não olha o interruptor: pontua sempre com e sem.
- **Nada por quadro no painel** em benchmark, latência, teste do olhar e piscadas rápidas: recompor a tela mexe na medida. Exceção: o guia de quem leva o celular, em que nada é
  medido, e só o desenho lê o estado por quadro.
- **Resolução não muda durante um teste** (no benchmark, só de uma configuração para outra); os resumos mostram a pedida e a
  recebida (a câmera pode entregar outra).
- **8 direções do teste do olhar:** a soma de duas execuções vive em `LiveScreen` (`EightWayRuns`), só em RAM; fechar o Lab zera.
- **Teste do olhar só pelo `LookTestRecorder`**, gravando ou não: nada chama o `LookTestProtocol` direto. O relógio dele fica parado durante cada
  chamada e o valor vai para o arquivo; é o que faz a gravação refeita em `:tools:replay` dar o mesmo resultado. Entrada nova no
  protocolo = evento novo no arquivo, e formato novo = `LookRecordingFormat.VERSION` maior (hoje 3; a 2 se lê no commit `9f79fca`, a 1 no `c04f4b6`).
- **Piscadas rápidas:** segundo plano, giro ou câmera parada encerram (sem pausa). A soma dos 30 min vive em `LiveScreen`, só em RAM, por orientação, modo
  e resolução; completa, a próxima contagem começa do zero.
- **Meta de falsos da piscada** só fica verde com ≥ 30 min efetivos somados em condições iguais (só em RAM).
- O modo leve (320×240, teto 15 fps, CPU) **aproxima** um aparelho de entrada, não o substitui: nenhum número dele vale como E1.

## O que é gravado (só isto)
Nada sai por cópia na nuvem nem por transferência entre aparelhos: `allowBackup=false` **e** as exclusões de `res/xml/data_extraction_rules.xml` e
`full_backup_content.xml` (tudo, como no `:app`; `allowBackup` sozinho não impede a transferência). `LabBackupTest`, em `:tools:replay`, trava.

| Onde | O quê |
| :--- | :--- |
| `SharedPreferences` `direction_calibration` | medianas e MAD por rotação, com 5 números da pose do neutro (formato 4, até 26 números; lê o 2 e o 3, sem pose; ignora o 1). "Apagar calibrações" limpa o arquivo inteiro |
| `lab_guided_test` | contador de execuções (alterna a ordem) e velocidade da guia |
| `lab_voice` | id da voz embutida, que vale também para o teste guiado |
| `lab_long_session` + `files/sessoes_longas/` | marcador de sessão aberta e CSV por minuto, em lote a cada 5 min; as 10 últimas |
| `cache/export/` | CSV que a pessoa exporta (`FileProvider`, sem permissão nova) |
| `files/gravacoes/` | **teste do olhar, só com "Começar gravando"** (TK-230): 44 pontos dos olhos, íris e narinas por quadro, matriz da cabeça e tudo o que entrou no roteiro, num zip por execução; compartilhado do próprio arquivo, sem cópia |

**Gravação do teste do olhar** (código em `src/recording/kotlin`, Kotlin puro, compilado também por `:tools:replay`; nunca em outro módulo):
- Só para o dono testar em si mesmo; outra pessoa exige termo de consentimento e nova decisão dele. Sem foto, sem os 478 pontos, sem `eyeLook*`.
- Escolha a cada execução, sem padrão. `facePointsListener` só fica ligado de "Começar gravando" até o fim, a saída ou o fechamento da tela.
- Em RAM até o teste acabar; abandonado, não grava. Teto de 18.000 quadros (~10 min): passou, o arquivo e a tela dizem "incompleta".
- Perdeu pontos (falha no ouvinte, ou quadro sem pontos depois do primeiro que os trouxe): também "incompleta", com esse motivo, e o leitor não
  sai com 0. Os quadros de antes de o ouvinte ligar vêm sem pontos e são normais.
- Provisório + troca de nome; falha aparece na tela e não deixa resto. "Apagar gravações" apaga a pasta inteira e vence uma escrita em curso.
- O arquivo nunca vai para o repositório, issue, PR ou log (`.gitignore`: `gravacao-olhar-*`).

CSV: vírgula, ponto decimal, ficha do aparelho e versão repetidas em cada linha. WAV do teste cego sai na pasta que a pessoa
escolher (SAF): só frases-padrão, nunca texto digitado (o do TTS do sistema passa por um temporário em `cache`, apagado logo).

## Voz
Ordem da cadeia (`labSpeechChain`): voz do sistema pt-BR **offline** → embutida (padrão faber fp32) → texto + bipe. **Voz do
sistema que só funciona com internet nunca é usada.** A velocidade da guia (1,0/1,3/1,6×) vale só para os testes guiados, nunca
para as frases do usuário.

## Modelos (baixados no build, fora do git; o app nunca baixa nada)
- `downloadFaceLandmarkerModel` (Apache-2.0) e `downloadPiperVoice<Voz>Model`/`Config`/`ModelCard`: URL fixa + SHA-256 conferido.
- `quantizePiperVoice<Voz>Int8` gera as int8 num venv (`prepareVoiceQuantVenv`; `python3` ≥ 3.12, outro com
  `-Pvoice.python=…`). A saída é determinística: SHA-256 diferente falha o build. `-Pvoice.int8.allowHashMismatch=true` só avisa,
  para quem compila em outra plataforma, e é recusada com `CI=true`.
- `.onnx` e `.task` entram **sem compressão** (`noCompress`): os motores mapeiam o arquivo direto do APK.

## Regras
- Permissões: só `CAMERA` e `VIBRATE` (checado no manifesto mesclado por `scripts/check-permissions`).
- minSdk 26; ABIs `arm64-v8a` e `armeabi-v7a`, **um APK por ABI** (split; sem APK universal). O release do app nunca depende de
  `:lab:*`.
- Sem gravação de quadros. Landmarks, só os 44 pontos da gravação do teste do olhar, acima; outra série real, só pela exceção de laboratório
  da arquitetura.

## Como testar
`./gradlew :lab:f0:assembleDebug` e `scripts/check-permissions` (precisam do SDK: sem ele, só a CI compila este módulo). Não há
teste automático de tela (o gravador, o formato e a pasta são provados em `:tools:replay:jvmTest`): o que depende da câmera, da voz ou do giro só se prova no aparelho.
- [`docs/f0/lab_roteiro.md`](../../docs/f0/lab_roteiro.md): passo a passo e o que anotar em cada teste; abra ao fazer um teste no
  aparelho ou ao mudar uma tela.
- [`docs/f0/lab_notas.md`](../../docs/f0/lab_notas.md): por que cada tempo e regra é assim, tabela do benchmark, orçamento de
  latência, vozes e tamanho do APK; abra antes de mudar um deles.
