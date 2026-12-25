# `:lab:f0`

**Tipo:** app Android (nunca publicado) · **Pacote:** `io.github.takeshinishikawa.comunicador.lab.f0`

## Responsabilidade
Bancada da Fase 0: prova técnica no aparelho (fps, p95, RAM, térmica, 1ª sílaba, acerto de direção) usando
`:vision`, `:gaze`, `:g2p` e `:voice`.

Hoje (L03 + L04): o **teste guiado por voz** (abaixo) e uma tela ao vivo — pede a câmera (explica, trata negação e "não perguntar de novo" com
atalho para as configurações), mostra a pré-visualização frontal e um painel com fps, latência de inferência p50/p95,
rosto sim/não, contadores do pipeline (em voo, descartes, fora de ordem, erros), abertura/pose, **orientação e se há
calibração**, **sinais brutos** (h, v íris, v blend), **sinais calibrados e direção das duas variantes** (blend e só
íris), **`eyeBlink` dos dois olhos e se o quadro conta como olho fechado** (com o limiar usado: relativo ao neutro
calibrado ou fixo), neutro (com MAD)/extremos de cada eixo (com aviso `FRACO` em lado de amplitude abaixo do mínimo
efetivo, que considera o ruído do neutro) e a ficha do aparelho (TK-038).
A direção grande (canto superior direito) é a da variante principal: blendshapes quando calibrados, senão só íris.
Tela sempre ligada (`keepScreenOn`, sem permissão). Botão **Teste da grade** (TK-064). Interruptor **Modo leve** (TK-039, ver abaixo). Botão
**Benchmark** (TK-039), **Sessão longa** (TK-041) e **Latência** (TK-045). Fica para depois: menu de experimentos, `GRAVADOR_FFS = false`.

## Teste guiado retrato × paisagem (botão **Teste guiado**, L04) — o roteiro principal da F0
Tudo por **voz** (`SpeechOrchestrator` de `:voice`, ordem do L07b: **voz do sistema pt-BR offline** (se houver) → voz
embutida (a escolhida em "Lab F0 · Voz"; padrão faber fp32) → texto + bipe; voz do sistema que só funciona com internet
nunca é usada; qual voz fala é indiferente para a medida; **velocidade da guia** lenta 1,0× / normal 1,3× (padrão) /
rápida 1,6×, escolhida na tela inicial e lembrada em `SharedPreferences` `lab_guided_test` — só a guia, não as
frases do usuário) e bipes curtos (`ToneGenerator`, sem permissão): **alvo apareceu** (bipe curto), **acerto** (agudo duplo),
**erro/tempo esgotado** (grave), **fim de parte**. A máquina de estados é `GuidedOrientationProtocol` de `:gaze`
(testada na JVM com relógio e fala falsos); a tela só fala, apita e desenha. Usa a mesma câmera e o mesmo Landmarker da
tela ao vivo (modo e resolução escolhidos antes).

Roteiro (a fala de cada instrução termina **antes** da coleta: fim da fala + 200 ms; falas curtas — a explicação fica
na preparação e nas introduções, e o que um bipe já diz não é falado):
1. Tela inicial (única parte com texto): aumentar o volume, ter suporte, rotação automática ligada, nº da execução e
   a ordem, qual voz vai falar (voz do sistema: motor, voz e se é offline; voz embutida de reserva) e o seletor
   **Voz da guia** (lenta/normal/rápida). **Começar** fica
   ativo logo que a voz do sistema offline responde (a embutida carrega em seguida, de reserva) ou, sem ela, quando a
   voz embutida carrega (até 20 s).
   **Ordem alternada:** execução ímpar = retrato → paisagem, par = paisagem → retrato (só um contador de execuções fica
   em `SharedPreferences` `lab_guided_test`, somado ao tocar em Começar); o resumo mostra a ordem. Assim o cansaço e o
   aprendizado não pesam sempre na mesma orientação — compare execuções das duas ordens. **Desinstalar zera o
contador** (cada APK da CI exige desinstalar antes): a 1ª execução de cada APK novo é sempre retrato → paisagem; para
a ordem paisagem → retrato, rode uma 2ª vez no mesmo APK.
2. Preparação falada: suporte, 40 a 50 cm, um pouco abaixo dos olhos, cabeça parada, só os olhos mexem.
3. Pede a orientação da 1ª parte (abaixo, retrato = tela a 0°). Em outra orientação, avisa por voz (e lembra a cada 8 s, citando a rotação automática)
   e espera; com a orientação certa, espera 1 s de rosto visível (a câmera reinicia ao girar). Sem rosto por 5 s, avisa.
4. Calibração por voz: a introdução pede o olhar "sempre para fora do celular, bem longe da borda"; depois "olhe o ponto
   do centro", "olhe para cima / para baixo / para a esquerda / para a direita", com "volte ao centro" entre um lado e
   outro (mesmos tempos do
   `DirectionCalibrationCollector`, um alvo por fala). Faltou amostra → "de novo". Lado com amplitude abaixo do mínimo
   na variante principal → **refaz esse lado por voz** (até 2 vezes por lado); se continuar fraco, segue e o resumo
   mostra "fracos" **das duas variantes** (o refazer segue a principal: lado fraco só na íris é limite do sinal, não
   do olhar). Coleta que falha recomeça a calibração até **3 vezes**; na 4ª falha, aviso por voz ("confira a luz e o
   rosto inteiro") e a parte fica **sem medida** (resumo: "CALIBRAÇÃO FALHOU"), seguindo para a outra orientação.
   A calibração não é salva (não mexe na da tela ao vivo).
5. Teste de 20 alvos (`DirectionAccuracyTrial`, com `pauseBeforeTarget`): com o centro estável, a voz fala só o lado
   ("Esquerda."; a introdução explica "para fora do celular"); só depois da fala (+ 200 ms) toca o bipe e o tempo do
   alvo (3 s) começa; o bipe de acerto/erro é a deixa para voltar ao ponto do centro (sem fala) e o descanso (0,5 s;
   o 1º, 1 s) começa logo. Centro estável por 300 ms (`CenterStabilityPolicy`) **nas duas variantes** — regra neutra:
   nem BLEND nem SÓ ÍRIS decide sozinha o início do alvo. Cada eixo conta como centro com |sinal calibrado| < 0,35
   **ou** a menos de 3 MAD do neutro (piso de ruído: com lado calibrado estreito, o próprio ruído do neutro passava de
   0,35 e o centro quase nunca ficava estável). Sem centro em 2,5 s, aviso "olhe o ponto do centro" e nova tentativa
   (o aviso nunca sai menos de 2,5 s depois do fim de outro); na 3ª perdida o alvo é **descartado**. **3 alvos seguidos
   descartados encerram a parte** ("não consegui ver seu olhar parado no centro"): o resumo marca CENTRO INSTÁVEL, os
   alvos que não rodaram contam como não acerto em /20 e o roteiro segue para a outra orientação (antes, 20 descartes =
   40 avisos e vários minutos sem resumo).
6. Pede a outra orientação (paisagem = 90° ou 270°), avisa se errado e espera → recalibra → teste.
7. Tela final com **retrato e paisagem lado a lado**.

**Tempos (antes → agora, L04 rápido):** a guia ficou ~4× menor e mais rápida. Esperas do roteiro num teste perfeito
(JVM, fala instantânea): 119,9 → 79,6 s; falas 105 → 67 (sem os 38 "volte ao centro" do teste); caracteres falados
4.731 → 1.566. Estimativa de fala (15 caracteres/s a 1,0×): ~331 s → ~90 s a 1,3×. Total estimado ~7,5 → ~3 min
(mais giro e reação reais). Por alvo: fala ~5,0 → ~0,6 s; descanso 1,0 → 0,5 s; espera do centro 3 → 2,5 s.
Iguais (validade): tempo do alvo 3 s, acerto/erro estável 300 ms, centro estável 300 ms, permanência 150 ms do
estimador, calibração 2 s / 1,5 s com 0,5 s descartados.

**Alvos além da borda:** os lados (calibração e teste) **não são pontos na tela**: a voz pede o olhar para fora do
celular, como no modo por direção do produto (o guia do Look to Speak diz "look all the way to the left, right and up"
e que "it's not enough to just look at the edges of the screen"). Pontos na tela, à mesma distância do centro, ficavam
a ≈ 25 mm ≈ 3,2° a 45 cm no A56 — perto do ruído, a medida não servia. Na tela fica só uma **seta grande na borda** do
lado pedido e o **ponto do centro**; o centro continua sendo o ponto no meio da tela. O resumo mostra "alvo: além da
borda" (sem distância/ângulo: a amplitude real está na calibração e a distância na mediana de `headZ`).

**Sem voz:** se a fala de uma etapa de coleta (calibração ou teste) cair em texto + bipe, o roteiro **pausa** e mostra
"Sem voz: instale uma voz Português (Brasil) offline no sistema…" com o passo a passo da voz do Google e atalho para as
configurações de voz; Continuar recria a voz do sistema, escolhe de novo a voz offline e repete o passo. Nunca há coleta com texto novo na tela, e nenhum texto aparece sobre a área dos
alvos (o texto de recurso só aparece fora da coleta: preparação, espera de orientação, fim de parte).

Durante calibração e teste não há texto a ler: fundo cinza-escuro, ponto no centro (aceso quando é o alvo ou no
descanso do teste), seta grande na borda do lado pedido (cinza enquanto a voz fala, amarela durante a coleta), barra fina de progresso no topo e botão grande **Pausar**
(canto inferior esquerdo). Pausar (ou ir para segundo plano) para a voz; **Continuar** recomeça o passo atual. **Qualquer
giro** no meio da calibração ou do teste — inclusive 90° ↔ 270° (continua paisagem, mas a câmera muda de lado) — é
interrupção: para, aviso por voz, espera a orientação certa e **refaz a calibração daquela parte** (girou durante a
pausa: o mesmo). Interrupções e pausas são contadas no resumo. Voltar (gesto) = pausar; na tela inicial ou final, sai.

**O que anotar (só o resumo final; pode fotografar a tela):** nº da execução e ordem; para cada orientação — acerto
das duas variantes (BLEND e SÓ ÍRIS) **sobre os 20 alvos** (descarte = não acerto) e sobre os válidos, por direção,
erros e "lido como", tempo médio, fração no centro no descanso, descartes e avisos de centro, interrupções/pausas,
lados refeitos, fracos de cada variante, recomeços, **diagnóstico do centro** por variante e eixo ("centro BLEND: h
95% (|h| 0,12) v 60% (|v| 0,41) limiar 0,35", sem sinal %), "CENTRO INSTÁVEL" e alvos que não rodaram, a velocidade
da guia, **medianas de `headZ` (cm), yaw e
pitch**, qual horizontal a variante blend usou e as amplitudes da calibração, fps/p50/p95 e modo/resolução; uma vez,
a ficha do aparelho. Diga também como apoiou o celular. Só agregados: nada é gravado além do contador de execuções.

## Teste da grade 3×4 (botão **Teste da grade**, TK-064)
Em retrato, por voz, **~1 min e meio** (75 s de pontos + ~15 s de fala a 1,3×). Uma regra só: "a cada bipe acende um
ponto: olhe para ele até o próximo". Roteiro e regras de parada em `GridTestProtocol` (`gaze/AGENTS.md`): calibração de 9
pontos, 24 alvos (2 por célula), "mexa a cabeça", 5 pontos de deriva, 12 alvos. **Tocar em qualquer lugar pausa** (um
botão cobriria uma célula); Continuar recomeça a fase; Sair com os 24 alvos prontos mostra o resultado. Usa a câmera, o
modo e a **resolução** escolhidos antes na tela ao vivo. Nenhum bipe de acerto/erro: resultados só no fim.

**O que anotar (fotografe; ou Exportar CSV, só agregados, uma linha por modelo × fase):** para 5 e 9 pontos, com
blendshapes e só íris — acertos/24 (estritos; "com borda" ao lado), acerto e erro em cm por linha, 2 linhas de cima ×
1,5 cm, fração dos quadros na célula, viés; deriva sem corrigir × cada uma das 3 fixações × média delas, contra meia
célula; pose da cabeça antes e depois (houve deriva de fato?); duração. **Confira a área da grade com uma régua:** os cm
vêm de `xdpi`/`ydpi` do aparelho, que podem estar errados (atenção a Samsung com resolução de tela reduzida, como o
Note10+ em FHD+). O percentual de acerto quase não depende disso.

**Sem prova ainda:** a DoD pede um aparelho de entrada (E1) e a TK-065, três voluntários. Uma sessão não decide a grade.

## Orientação (retrato e paisagem)
Sem `screenOrientation`: gira com o aparelho (rotação automática ligada). `configChanges` no manifesto: girar **não
recria a Activity**; a tela lê a rotação por `DisplayListener` (pega também 90° ↔ 270°, que não muda a configuração),
cancela a coleta e abre uma nova, que só liga câmera e Landmarker depois que a anterior desligou por completo (mesma
garantia da troca de modo leve); os casos de uso da câmera são recriados com a rotação nova, com `setTargetRotation`
explícito pela rotação do display (e atualizado por `DisplayListener` em `:vision` enquanto a câmera está ligada). Girar durante a
calibração a interrompe (refaça).

## Calibração de direção (botão Calibrar/Recalibrar)
Fundo preto, cabeça parada: 1 s para achar o ponto (cinza), depois `DirectionCalibrationCollector` de `:gaze` — centro
2 s, cima, baixo, esquerda e direita 1,5 s cada (ponto junto à borda da área segura), descarta 0,5 s de cada alvo,
mediana dos sinais das duas variantes, rejeita sem rosto/olhos fechados (relativo ao centro do 2º alvo em diante) e
refaz o alvo se faltar amostra (até 3 tentativas). **Calibração incompleta** (algum lado `FRACO`: esquerda, direita,
cima ou baixo de uma variante) não é salva direto: a tela avisa quais lados e oferece **Recalibrar**, **Usar mesmo
assim** ou **Descartar**. Guardada **por rotação** (0°, 90°, 180°, 270°) em `SharedPreferences` (`CalibrationStore`,
versão 2): só agregados — medianas, MAD do neutro por eixo e abertura/`eyeBlink` do centro e do alvo de baixo (piso da
piscada longa; opcional, calibração salva antes carrega sem ele) (até 16 números por
rotação), nunca séries nem quadros; `allowBackup=false`. Calibrações da versão anterior são ignoradas (recalibre). A
mesma calibração vale para os modos padrão e leve.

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

## Benchmark de configurações (botão Benchmark, TK-039)
Usa a câmera e o Landmarker da tela ao vivo (força a configuração; nunca dois Landmarkers). 5 configurações, **ordem
aleatória** (semente na tela e no CSV), todas a 30 fps alvo:

| id | delegado | resolução | blendshapes |
| :--- | :--- | :--- | :--- |
| `cpu-640-blend` (padrão) | CPU | 640×480 | sim |
| `gpu-640-blend` | GPU (cai para CPU se não criar; marcado) | 640×480 | sim |
| `cpu-640-sem` | CPU | 640×480 | não |
| `cpu-480-blend` | CPU | 480×360 | sim |
| `cpu-480-sem` | CPU | 480×360 | não |

**CPU 2 × 4 threads não entra:** o MediaPipe Tasks (Android) não expõe o número de threads (mesmo motivo do
`cpuThreads` não aplicado no modo leve). O degrau "CPU 2 threads" da escada (arquitetura §5) precisa de outra via
(LiteRT direto) se a F0 mostrar que importa.

Cada configuração: abre câmera e Landmarker (mede o **1º resultado**, custo de trocar de degrau), aquece 5 s, mede
**N s** (10/20/30, padrão 20) e **desliga a câmera 10 s** antes da próxima (esfria; ordem aleatória contra o viés
térmico). Mede: fps, fração com rosto, p50/p95 por etapa de `:vision` (câmera, conversão, inferência, extração), PSS
máximo (`Debug.MemoryInfo` a cada 5 s), descartes e erros no período, resolução recebida, delegado efetivo, temperatura
da bateria no início e no fim, status térmico e headroom no fim. Girar, sair do app ou apagar a tela **interrompe** (a
coleta muda de geração) e o resultado diz "refaça". No benchmark o painel não recompõe a cada quadro (menos ruído); a
pré-visualização continua. Resultado em tela (fotografe) e **Exportar CSV** pela folha de compartilhamento do Android
(`FileProvider`, sem permissão nova; arquivo em `cache/export/`, só agregados). O CSV repete em cada linha a ficha do
aparelho (modelo, SoC, RAM, Android, versão do app) para juntar CSVs de aparelhos diferentes. Separador vírgula, ponto
decimal.

## Sessão longa (botão Sessão longa, TK-041)
Mesma câmera/configuração da tela ao vivo (escolha modo e resolução antes). **Uma linha por minuto** até **Encerrar e
salvar** (meta da F0: 4 h): janela real, 1º plano sim/não, resultados, **fps sustentado**, rosto %, inferência p50/p95,
p95 de câmera e conversão, **entrega p95** (quadro chegou ao app → coletado pela tela: etapas + fila), **temperatura e
nível da bateria** e se carrega (`ACTION_BATTERY_CHANGED` fixo, sem receptor), **status térmico** atual e **máximo do
minuto** (`addThermalStatusListener`, API 29+), **headroom** (`getThermalHeadroom(10)`, API 30+, 1×/min), PSS,
configuração, resolução recebida, orientação, evento e a ficha do aparelho. Em 2º plano a câmera para e as linhas seguem
com `primeiro_plano = 0` (fps 0): o registro mostra a interrupção. Se o Android congelar o processo em 2º plano, as
linhas param; ao voltar, a próxima linha cobre o buraco (ver `hora` e `janela_s`), sem rajada de minutos vazios.

**Escrita em lote a cada 5 min** (o registro não pode aquecer o aparelho) em `files/sessoes_longas/sessao_<data>.csv`
(armazenamento interno; `allowBackup=false`; guarda as 10 últimas). Só números. **Marcador** em `SharedPreferences`
(`lab_long_session`), aberto ao começar e fechado ao encerrar: aberto na próxima abertura do lab = a sessão terminou sem
encerrar; o lab avisa (com o motivo de `getHistoricalProcessExitReasons`, API 30+: falha, ANR, memória baixa, forçar
parada…) e acrescenta uma linha de **evento** ao arquivo. Até 5 min finais se perdem nesse caso. Tela destruída ou
recriada com a sessão aberta grava na hora e marca o evento. **Exportar última** pela folha de compartilhamento.
Voltar (gesto) não encerra. Tela ligada pelo `keepScreenOn` da tela ao vivo.

## Tela de latência (botão Latência, TK-045)
Fundo preto; **quadrado de alto contraste** (150 dp, borda cinza) junto ao topo, perto da câmera frontal, que troca
**branco ↔ preto** no instante em que a direção principal muda (blend calibrado se houver, senão só íris; mudanças só
entre direções conhecidas, sem rosto não troca), com a letra da direção. Um **2º celular filma em câmera lenta**
(240 fps) o rosto e o quadrado juntos: ponta a ponta = do olho começar a mexer até o quadrado trocar. Precisa de
calibração na orientação atual (sem ela, aviso e o quadrado não troca).

**Carimbos por etapa, p50/p95** (desde a entrada ou **Zerar**), com o orçamento da arquitetura §4 (E1, p95 ≤ 150 ms) e
`ESTOURO` em vermelho por etapa: câmera (sensor → app, 40), conversão (8, junto com a fila), inferência (50), extração +
estimador das duas variantes (5), **render** (mudança detectada → `drawBehind` do quadro com o marcador novo, 35; lido
só na fase de desenho) e "app → tela" (conversão + inferência + extração + fila; fila ≈ diferença das medianas). Soma
das p95 (pessimista). O tempo até a tela acender (≈ 1 quadro de exibição) não entra: fila e exibição = ponta a ponta do
vídeo − soma das etapas. **Exportar CSV** (uma linha por etapa, com condições e ficha). Nada é gravado sem exportar.

## Spike de voz (TK-051, ícone "Lab F0 · Voz")
Activity própria (`VoiceActivity`, segunda entrada no launcher; não mexe na tela ao vivo). Ao abrir, carrega a voz
embutida escolhida (`OnnxPiperEngine` de `:voice`) e mostra voz, tamanho do modelo, carga, 1ª inferência fria, PSS
antes/depois e nº de threads (seletor 1/2/4: recria a sessão; trocar voz ou threads durante a carga não vaza a sessão
anterior).

**Voz do sistema (L07b):** mostra o motor padrão (ex.: Google `com.google.android.tts`, Samsung `com.samsung.SMT`), a
voz pt-BR **offline** escolhida (nome, qualidade, latência) ou por que ficou fora (só voz por internet/não baixada, ou
sem português), a **cadeia ativa** (ex.: `SISTEMA (offline) → EMBUTIDO → TEXTO+BIPE`), o passo a passo para usar a voz
do Google, **Configurar voz do sistema** (abre "Saída de texto para voz") e **Verificar de novo** (recria o motor depois
de mudar a configuração).

**Seletor de voz embutida (L07b):** `faber fp32` (como publicada, 63 MB, padrão), `faber int8`, `cadu int8`, `jeff int8`
(≈ 18,7 MB cada, geradas no build). A escolha fica em `SharedPreferences` `lab_voice` (só o id) e vale também para o
teste guiado (reserva da voz do sistema). Compare a mesma frase nas quatro e anote o **RTF** de cada uma (a int8 foi
6–9× mais lenta que a fp32 na CPU x86 da CI; no ARM pode ser diferente — RTF perto de 1 ou acima = inviável).

Campo de texto + frases-padrão ("Sim", "Não", "Estou com dor", "Quero água", "Chame alguém"), **Falar**/**Parar**.
Depois de cada fala: motor que falou e tentativas da cadeia, voz embutida usada, **1ª amostra audível** e total (da
chamada, pela cadeia), síntese da 1ª frase e total, áudio, **RTF**, PSS antes/depois, fonemas (G2P) do texto e fonemas
fora do mapa da voz. Interruptor **câmera + Face Landmarker ligados** (640×480, 30 fps; pede a câmera só aqui) com
fps/p50/p95 e miniatura da câmera, para medir a voz sob carga. Interruptores **Motor embutido** e **Voz do sistema**
tiram o motor da cadeia para forçar o próximo (a voz do sistema só entra se for offline; texto + bipe sempre ativo).
**Créditos**: atribuição das três vozes (faber: Hi-Fi TTS, CC BY 4.0, com links da licença e do SLR109 abertos por
`Intent`; cadu/jeff: base rdh CC0; datasets CC0; aviso de que as int8 são modificadas), ONNX Runtime (copyright
Microsoft e texto integral da licença MIT), MediaPipe e os três MODEL_CARDs empacotados. Nada é gravado.

**Exportar WAVs (TK-059):** pede uma pasta pelo seletor do sistema (SAF, sem permissão) e grava as 5 frases-padrão
em **cada voz embutida** (faber fp32 e int8, cadu e jeff int8; carregadas uma de cada vez e fechadas) e na voz do
sistema (se houver voz offline), com nomes cegos embaralhados (`amostra_01.wav`…) e a chave
`chave_NAO_MOSTRAR_AOS_OUVINTES.csv` (arquivo; frase; motor — `embutida_piper_<id>` ou `sistema`; RMS final em dBFS).
Assim um só teste cego compara fp32 × int8 e faber × cadu × jeff × sistema. **Volume igualado** entre motores (mesmo
RMS dos trechos com fala, alvo -20 dBFS ou menos se alguma amostra saturaria) para não enviesar o teste cego; WAV do
sistema fora de PCM 16-bit mono sai como veio, marcado `nao_igualado`. Use uma pasta vazia (os nomes se repetem a
cada exportação). Só texto fixo sintetizado: nada digitado, nada da câmera. A versão completa do TK-059 (1.000
palavras + 50 frases) depende da lista de frases.

## Tamanho do APK
Com o L07b o APK arm64 de debug tem **181,96 MB** (181.955.861 bytes; artefato zipado da CI ≈ 136 MB; antes ≈ 126 MB e
≈ 97 MB zipado): faber fp32 (63,2 MB, sem compressão) + três int8 (3 × 18,65 MB) + ONNX Runtime completo (~29 MB de
`.so`) + Face Landmarker (3,7 MB). **Proposta:** é um APK de laboratório; o fp32 da faber fica só como referência do
teste fp32 × int8. Depois do teste no aparelho (RTF) e com ouvintes (TK-060), ficam **uma** forma por voz: se a int8
passar, sai a fp32 (≈ −63 MB); se não passar, saem as int8 e fica só a voz fp32 escolhida. Fica para tarefa própria o
**build reduzido do ONNX Runtime** (só os operadores do Piper/VITS, formato ORT; corta boa parte da `.so`).

## API pública prevista
Nenhuma (app final). Telas de painel de medição nos próximos lotes.

## Regras
- Permissões: só `CAMERA` e `VIBRATE` (checado no manifesto mesclado por `scripts/check-permissions`).
- minSdk 26; ABIs `arm64-v8a` e `armeabi-v7a`, **um APK por ABI** (split; sem APK universal). O release do app nunca depende de `:lab:*`.
- Sem gravação de quadros/landmarks; séries reais só pela exceção de laboratório da arquitetura.

## Modelos
Vozes Piper pt_BR medium **faber, cadu e jeff** (TK-048, L07b): `.onnx` fp32 + `.onnx.json` + `MODEL_CARD` baixados
**no build** pelas tarefas `downloadPiperVoice<Voz>Model`/`…Config`/`…ModelCard` de um commit fixo do
`rhasspy/piper-voices` (`97f21836`, URL imutável + SHA-256 conferido). Os `.onnx.json` das três são iguais fora o nome
(`phoneme_type` espeak, mesmo `phoneme_id_map` de 166 IDs, `num_symbols` 256, 22.050 Hz, 1 locutor, `piper_version`
1.5.0): o "requires Piper 1.5" dos MODEL_CARDs é o mesmo da faber, que já roda no nosso runner + G2P próprio.
- **int8:** `quantizePiperVoice<Voz>Int8` roda `scripts/voice/quantize_piper_int8.py` (quantização dinâmica do ONNX
  Runtime, pesos uint8) num venv criado por `prepareVoiceQuantVenv` com `pip --require-hashes --only-binary=:all:` a
  partir de `scripts/voice/requirements-quant.txt` (onnxruntime 1.28.0 — a mesma do AAR —, onnx 1.24.0, numpy 2.5.5 e
  dependências, todas com hash). A saída é **determinística** e o SHA-256 dela é conferido; outro resultado falha o
  build (`-Pvoice.int8.allowHashMismatch=true` só avisa, para quem compila em outra plataforma; recusada com `CI=true`). Precisa de `python3`
  ≥ 3.12 com `venv` (conferido antes; outro: `-Pvoice.python=…`). Nada do Python vai para o APK.
- **No APK:** `pt_BR-faber-medium.onnx` (fp32), `pt_BR-{faber,cadu,jeff}-medium.int8.onnx`, os três `.onnx.json` e
  `MODEL_CARD`s; o fp32 de cadu/jeff só alimenta a quantização. Assets gerados com `noCompress += "onnx"`, fora do git.

`face_landmarker.task` (MediaPipe, float16 v1, Apache-2.0) é baixado **no build** pela tarefa
`downloadFaceLandmarkerModel` (URL versionada + SHA-256 conferido), entra como asset gerado sem compressão
(`noCompress += "task"`) e nunca vai para o git (`.gitignore`). O app nunca baixa nada.

## Teste de acerto (removido)
A tela/botão **Teste de acerto** (não guiado) saiu do lab: confundia com o **Teste guiado**, que já mede o acerto das
duas variantes em retrato e paisagem com voz. `DirectionAccuracyTrial` de `:gaze` continua (o guiado usa).

## Resolução dos testes (TK-042)
Seletor **Resolução 640×480 / 480×360** na tela ao vivo (só no modo padrão; o modo leve usa 320×240). Trocar recomeça
a coleta (nunca muda durante um teste: os testes são interrompidos por troca, como na rotação). Os resumos do teste guiado e do teste de
piscada mostram **pedido e recebido**, com aviso quando a câmera entregou outra resolução (a
câmera escolhe a suportada mais próxima; 480×360 pode não existir e virar 640×480 — confira no resumo).

## Teste de piscada (botão Teste de piscada, TK-036)
`LongBlinkTrial` de `:gaze` sobre o `LongBlinkDetector` (olho fechado relativo ao neutro e ao BAIXO calibrados da
rotação atual; sem calibração, limite fixo e aviso na tela). Antes de começar: fase natural **10 min** (ou 2 min de ensaio), piscada
mínima **700/1.000/1.500 ms** (padrão 1.000, a confirmar na F0) e **10 ou 20 pedidos**.
1. **Natural:** cronômetro e falsos até agora; a pessoa segue com os olhos um ponto que alterna entre os alvos
   (`NATURAL_SCHEDULE`, ciclo de 16 s com **BAIXO sustentado de 2 s, 3 s e 1,5 s**, o cenário em que a pálpebra cai).
   Toda piscada longa detectada é falso; os falsos com o ponto embaixo são contados à parte.
2. **Pedidos:** ponto cinza no centro (descanso aleatório 3–6 s), depois ponto aceso e "PISQUE LONGO AGORA" por até
   5 s. Acerto = piscada longa começada depois do pedido; reação = do pedido até reabrir (inclui a piscada mínima).
**Pular para os pedidos** e **Encerrar** não perdem o que já foi contado; girar, trocar o modo leve ou ir para segundo
plano encerra e mostra o resumo parcial. Resumo exibido (fotografe ou anote): tempo natural, sem rosto e **efetivo**
(natural − sem rosto); falsos e **falsos por 10 min efetivos** da sessão (marcado como extrapolado se < 10 min); tempo
e falsos com o ponto embaixo; **acumulado** das sessões com mesma orientação, modo, resolução, piscada mínima e
calibração desde que o app abriu (só em RAM): a meta (≤ 1 por 10 min) **só fica verde com ≥ 30 min efetivos
somados**; antes disso aparece "AMOSTRA INSUFICIENTE" (amarelo); vermelho se ≥ 30 min e acima da meta; histograma agregado das durações,
acertos/pedidos, perdas, falsos na fase de pedidos, reação média/mín/máx, fechamento médio, cancelados por perda de
rosto, orientação, modo, resolução pedida/recebida, fps/p50/p95 e ficha do aparelho. **Nada é gravado** (sem CSV nesta
versão).

## Como testar (calibração)
Com o celular num suporte, calibrar em retrato, girar para paisagem (o painel mostra a orientação e "calibração NÃO"),
calibrar de novo, voltar para retrato: a calibração de retrato volta sozinha. Olhar o centro deve dar CENTRO nas duas.
Depois, o **Teste guiado** (retrato e paisagem, por voz).

## Como testar
`./gradlew :lab:f0:assembleDebug` e `scripts/check-permissions`. No aparelho: abrir o lab, anotar fps e p50/p95 no modo padrão por
~1 min; ligar o modo leve e conferir no painel `modo LEVE`, `recebido` perto de 320×240, `alvo/teto 15 fps`, fps medido
≤ 15 e descartes por taxa subindo; desligar e conferir que volta a 640×480/30 fps sem erro nem "em voo" preso em 1. A CI publica um APK por ABI (14 dias): **`lab-f0-debug-apk-arm64`** (principal; quase todo aparelho atual) e
`lab-f0-debug-apk-armv7` (só para aparelho de entrada com Android 32 bits).
