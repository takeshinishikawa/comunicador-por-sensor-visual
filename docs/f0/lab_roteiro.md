# Laboratório da Fase 0: roteiro de cada teste no aparelho

**Quando abrir:** para fazer um teste no aparelho, ou antes de mudar o que uma tela do `:lab:f0` pede, fala ou mostra. Quem
participa, condições (distância, luz, postura) e critérios de parada: [`protocolo.md`](protocolo.md). Por que cada teste é
assim: [`lab_notas.md`](lab_notas.md). Guia do código: [`lab/f0/AGENTS.md`](../../lab/f0/AGENTS.md).

Todos os testes: celular num suporte, volume alto, rotação automática ligada. Nenhuma imagem é gravada; números do rosto, só no teste do
olhar e só se você escolher **Começar gravando**. **Nos testes guiado, de
movimento, do olhar e de piscada, os resultados ficam só na tela final: fotografe ou anote antes de sair.** Benchmark e latência só viram
arquivo se você tocar em **Exportar CSV**; a sessão longa grava sozinha um CSV, uma linha por minuto. Diga também como apoiou
o celular.

## Instalar
A CI publica um APK por ABI, guardado por 14 dias: `lab-f0-debug-apk-arm64-run<N>` (principal; quase todo aparelho atual) e
`lab-f0-debug-apk-armv7-run<N>` (só para aparelho de entrada com Android 32 bits). Cada APK da CI exige **desinstalar o
anterior antes**; isso apaga calibrações, escolhas e o contador de execuções. A versão aparece na tela ao vivo.

## Tela ao vivo (conferência rápida)
1. Anote fps e p50/p95 no modo padrão por ~1 min.
2. Ligue o **Modo leve** e confira no painel: `modo LEVE`, `recebido` perto de 320×240, `alvo/teto 15 fps`, fps medido ≤ 15 e
   descartes por taxa subindo. Anote o diâmetro da íris (px) junto com fps/p95.
3. Desligue e confira que volta a 640×480 e 30 fps sem erro nem "em voo" preso em 1.

**Resolução 640×480 / 480×360** (TK-042, só no modo padrão): escolha antes dos testes. Os resumos do teste guiado, do olhar e
da piscada mostram **pedido e recebido**, com aviso quando a câmera entregou outra resolução (ela escolhe a suportada mais
próxima; 480×360 pode não existir e virar 640×480: confira no resumo).

## Calibrar (botão Calibrar/Recalibrar)
Cabeça parada, olhar para cada ponto: 1 s para achar o ponto (cinza), depois centro 2 s, cima, baixo, esquerda e direita
1,5 s cada; falta de amostra refaz o alvo, até 3 tentativas. Se aparecer **calibração incompleta** (lado `FRACO`), escolha
**Recalibrar**, **Usar mesmo assim** ou **Descartar**. Girar durante a calibração a interrompe: refaça.

Conferir a calibração por rotação: calibre em retrato, gire para paisagem (o painel mostra a orientação e "calibração
NÃO"), calibre de novo, volte para retrato: a calibração de retrato volta sozinha. Olhar o centro deve dar CENTRO nas duas.
Depois, faça o teste guiado.

**Compensar movimento** (interruptor, ligado ao abrir): calibre, olhe o centro e mexa a cabeça ou o celular; a direção deve
seguir em CENTRO. Desligue para comparar, sem recalibrar. O painel mostra o quanto foi descontado. Calibração salva por versão
antiga aparece como "INATIVA": recalibre. **Apagar calibrações** remove as de todas as rotações.

## Teste guiado retrato × paisagem (botão Teste guiado): o roteiro principal da F0
~3 min, tudo por voz; a tela inicial é a única parte com texto.

**Bipes:** alvo apareceu (curto), acerto (agudo duplo), erro ou tempo esgotado (grave), fim de parte.

1. **Tela inicial:** aumente o volume, tenha o suporte, ligue a rotação automática. Ela mostra o nº da execução e a ordem, a
   voz que vai falar (voz do sistema: motor, voz e se é offline; voz embutida de reserva) e o seletor **Voz da guia** (lenta
   1,0× / normal 1,3×, padrão / rápida 1,6×; vale só para a guia, não para as frases do usuário). **Começar** fica ativo logo
   que a voz do sistema offline responde (a embutida carrega em seguida, de reserva) ou, sem ela, quando a voz embutida
   carrega (até 20 s).
2. **Ordem alternada:** execução ímpar = retrato → paisagem; par = paisagem → retrato. Compare execuções das duas ordens.
   Desinstalar zera o contador: a 1ª execução de cada APK novo é sempre retrato → paisagem; para a outra ordem, rode uma 2ª
   vez no mesmo APK.
3. **Preparação falada:** suporte, uns 45 cm (40 a 50), um pouco abaixo dos olhos, cabeça parada, só os olhos mexem.
4. **Orientação da 1ª parte** (retrato = tela a 0°). Em outra orientação, avisa por voz (e lembra a cada 8 s, citando a
   rotação automática) e espera; na certa, espera 1 s de rosto visível (a câmera reinicia ao girar). Sem rosto por 5 s, avisa.
   Depois de **60 s de espera** (aqui ou depois de um giro), termina o lembrete em curso, avisa por voz, encerra e
   mostra o resumo com o que já estiver pronto.
5. **Calibração por voz:** olhar "sempre para fora do celular, bem longe da borda"; centro, cima, baixo, esquerda, direita,
   com "volte ao centro" entre um lado e outro. Faltou amostra → "de novo". Lado fraco na variante principal → refaz esse lado
   (até 2 vezes por lado); se continuar fraco, segue e o resumo mostra "fracos" das duas variantes. Coleta que falha recomeça
   até 3 vezes; na 4ª falha, aviso por voz ("confira a luz e se o rosto aparece inteiro") e a parte fica **sem medida**
   (resumo: "CALIBRAÇÃO FALHOU"), seguindo para a outra orientação. Esta calibração não é salva (não mexe na da tela ao vivo).
6. **Teste de 20 alvos:** com o centro estável por 300 ms, a voz fala só o lado ("Esquerda."); 200 ms depois da fala toca o
   bipe e correm 3 s. O bipe de acerto/erro é a deixa para voltar ao ponto do centro; o descanso (0,5 s; o 1º, 1 s) começa
   logo. Sem centro em 2,5 s, aviso "olhe o ponto do centro" e nova tentativa; na 3ª perdida o alvo é **descartado**. **3 alvos
   seguidos descartados encerram a parte** ("não consegui ver seu olhar parado no centro"): o resumo marca CENTRO INSTÁVEL, os
   alvos que não rodaram contam como não acerto em /20 e o roteiro segue para a outra orientação.
7. **2ª orientação** (paisagem = 90° ou 270°): recalibra e testa de novo. No fim, retrato e paisagem lado a lado.

Durante calibração e teste não há texto a ler: fundo cinza-escuro, ponto no centro (aceso quando é o alvo ou no descanso do
teste), seta grande na borda do lado pedido (cinza enquanto a voz fala, amarela durante a coleta), barra fina de progresso no
topo e botão grande **Pausar** (canto inferior esquerdo).

- **Pausar** (ou ir para segundo plano) para a voz; **Continuar** recomeça o passo atual. Voltar (gesto) = pausar; na tela
  inicial ou final, sai. **Sair do teste** (ou Voltar) na pausa mostra o resumo se uma parte já terminou; senão, sai. A parte
  em andamento se perde.
- **Câmera parada** por 3 s na coleta, ou falha da câmera: avisa por voz e pausa. Vá para a tela inicial do celular e
  volte (isso religa a câmera) e toque em **Continuar**. Se repetir, saia do teste (fotografe o resumo, se houver) e reabra o
  app.
- **Qualquer giro** no meio da calibração ou do teste, inclusive 90° ↔ 270°, interrompe: aviso por voz, espera a orientação
  certa e refaz a calibração daquela parte (girou durante a pausa: o mesmo).
- **"Sem voz":** a fala de uma etapa de coleta não saiu, e o roteiro pausou. A tela dá o passo a passo da voz do Google e o
  atalho para as configurações de voz; Continuar procura de novo a voz offline e repete o passo.

**O que anotar** (só o resumo final): nº da execução e ordem; velocidade da guia; para cada orientação:
- acerto das duas variantes (BLEND e SÓ ÍRIS) **sobre os 20 alvos** (descarte = não acerto) e sobre os válidos, por direção,
  erros e "lido como", tempo médio;
- fração no centro no descanso, descartes e avisos de centro, "CENTRO INSTÁVEL" e alvos que não rodaram;
- **diagnóstico do centro** por variante e eixo ("centro BLEND: h 95% (|h| 0,12) v 60% (|v| 0,41) limiar 0,35", sem sinal %);
- a linha "TERMINOU ANTES", se houver; interrupções/pausas, lados refeitos, fracos de cada variante, recomeços;
- **medianas de `headZ` (cm), yaw e pitch**; qual horizontal a variante blend usou e as amplitudes da calibração;
- fps/p50/p95 e modo/resolução; uma vez, a ficha do aparelho.

## Teste de movimento (botão Teste de movimento, TK-221)
Mede as direções parado e depois de mover, **sem recalibrar**, com e sem compensação nos mesmos quadros. ~4 min, tudo por voz,
na orientação em que o celular estiver.
1. Bateria carregada (o resumo traz o fps). Celular num suporte que deslize na mesa, a ~40 cm. Toque em
   **Começar** e siga a voz: calibração e 12 pedidos parado.
2. Três movimentos, cada um com 12 pedidos: abaixar um pouco o queixo; voltar a cabeça e empurrar o celular **meio palmo** para o
   lado; voltar o celular ao meio e afastá-lo um palmo. O teste espera você parar (até 10 s) e mede como estiver.
3. **Fotografe o resumo**: por etapa, acerto e direção falsa no centro (sem → com compensação), quanto mudaram distância, ângulos
   e posição do rosto, e o deslocamento do centro medido | previsto.

"Movimento não percebido" = a espera acabou sem ver o movimento parar: confira os números de "mudou". Sair na pausa como no
teste guiado; **Continuar** depois de um movimento pede o movimento de novo e repete a etapa. Giro depois
da 1ª medida: volte à posição de antes e a etapa é repetida; em 60 s sem voltar, acaba com as etapas prontas. **Uma sessão de uma pessoa não decide o ganho nem o limite.**

## Teste do olhar (botão Teste do olhar, TK-228)
Em **retrato**, tudo por voz, **~3 min**. Mede se dá para saber o ponto da tela, e não só a direção. Uma pessoa sozinha faz.
Celular em pé num suporte **firme**, na altura dos olhos, a ~40 cm, com um palmo livre **à direita** dele. No lugar do teste da grade.

| Etapa | O que fazer | Toque na tela |
| :--- | :--- | :--- |
| Começo | se a voz disser que o celular está baixo, alto, de lado ou torto, arrumar (até 15 s; segue assim mesmo) | não pausa enquanto espera |
| 9 pontos e 24 alvos | só **olhar** cada ponto que acender; cabeça parada. "Saiu da posição da calibração": voltar o celular ou a cabeça para o lugar (até 10 s) | pausa, menos nessa espera |
| Levar o celular | **deslizar** o celular com o suporte **meio palmo à direita**, sem girar. Bipe mais rápido = mais perto. Soltar quando a voz mandar e esperar parado (até 30 s) | não pausa |
| 12 alvos | só **olhar** cada ponto | pausa |
| Direções (3 rodadas de meio + 8) | **ouvir** o lado e olhar **para fora do celular**, para ele, até a voz dizer o próximo; "Meio": o meio da tela. Não precisa ver a seta | pausa |

O gesto ou botão **voltar** e sair do app pausam sempre. **Continuar** refaz só a etapa interrompida (nos 9 pontos ou nos 24 alvos,
volta aos 9 pontos). Girou o celular: a voz avisa; volte para em pé. **Sair** na pausa com os 24
alvos prontos mostra o que houver.

**Começar gravando ou sem gravar:** o teste é o mesmo. Gravando, o Lab guarda 44 pontos dos olhos, íris e narinas e a posição da cabeça, sem
foto, para refazer as contas no computador sem outra sessão. **Só para o responsável pelo projeto testar em si mesmo; não grave outra pessoa.**
1. No fim, espere aparecer **Gravação guardada** (uns segundos) e só então saia ou toque em **Compartilhar**. São uns 3 MB por execução.
2. O arquivo fica só no celular até você compartilhar. As gravações guardadas aparecem na tela inicial do teste.
3. Depois de enviar, **Apagar gravações** tira tudo do Lab, mas não o que já foi compartilhado. Desinstalar o Lab também apaga: compartilhe antes
   de instalar outra versão.

**Faça duas execuções, sem fechar o Lab:** as 8 direções somam a execução anterior com a atual (nunca mais de duas). **Zerar soma**, na
tela inicial do teste, ou fechar o Lab recomeça.

**"Esta execução NÃO vale"** na primeira linha: o celular ou a cabeça ficou mais de 1 s fora da posição da calibração durante os 24
alvos. Refaça; ela também não soma nas 8 direções.

**O que fotografar:** o resumo inteiro, em 1 ou 2 fotos. Na ordem: vereditos (verde passou, vermelho não passou, amarelo não medido e
por quê), erro dos 3 modelos, números por eixo, cabeça, acertos por direção, **posição por etapa** (altura, lado e distância), incidentes
e régua. Os números 2 e 3 são os das mudanças do estudo: 8 direções e recentrar (a 1, efeito da cabeça, saiu em 27/12/2026).
- **Régua:** meça o quadrado do fim com uma régua. Deve ter **4,0 cm** de lado; se não tiver, anote a medida (os cm vêm de
  `xdpi`/`ydpi` do aparelho, que podem estar errados; atenção a Samsung com resolução reduzida, como o Note10+ em FHD+).
- Os critérios foram escritos antes ([`gaze_notas.md`](gaze_notas.md), `LookCriteria`) e não mudam depois do resultado. **8 direções
  PASSOU** ainda depende de outro teste: 2 min de descanso sem nenhuma escolha.

## Teste de piscada (botão Teste de piscada, TK-036)
Calibre antes na mesma rotação (sem calibração vale um limite fixo, com aviso na tela). Escolha: fase natural **10 min** (ou
2 min de ensaio), piscada mínima **700/1.000/1.500 ms** (padrão 1.000, a confirmar na F0) e **10 ou 20 pedidos**.
1. **Natural:** siga com os olhos o ponto, sem piscar de propósito. Ele fica embaixo por 1,5 a 3 s várias vezes, o cenário em
   que a pálpebra cai. Toda piscada longa detectada é falso; os falsos com o ponto embaixo são contados à parte.
2. **Pedidos:** ponto cinza no centro (descanso aleatório de 3 a 6 s), depois ponto aceso e "PISQUE LONGO AGORA" por até 5 s.
   Acerto = piscada longa começada depois do pedido; reação = do pedido até reabrir (inclui a piscada mínima).

**Pular para os pedidos** e **Encerrar** não perdem o que já foi contado; girar, trocar o modo leve ou ir para segundo plano
encerra e mostra o resumo parcial.

**O que anotar:** tempo natural, sem rosto e **efetivo** (natural − sem rosto); falsos e **falsos por 10 min efetivos** (marcado
como extrapolado se < 10 min); tempo e falsos com o ponto embaixo; **acumulado** das sessões com mesma orientação, modo,
resolução, piscada mínima e calibração desde que o app abriu (só em RAM); histograma das durações; acertos/pedidos, perdas,
falsos na fase de pedidos, reação média/mín/máx, fechamento médio, cancelados por perda de rosto; orientação, modo, resolução
pedida/recebida, fps/p50/p95 e ficha do aparelho. Não há CSV nesta versão.

**A meta (≤ 1 falso por 10 min) só fica verde com ≥ 30 min efetivos somados**; antes disso aparece "AMOSTRA INSUFICIENTE"
(amarelo); vermelho se ≥ 30 min e acima da meta. Não feche o app entre as sessões: o acumulado se perde.

## Piscadas rápidas (Teste de piscada → Piscadas rápidas, TK-243)
1. Apoie o celular ao lado da TV ou logo abaixo dela, com o rosto na câmera, e calibre nessa posição.
2. **Teste guiado (3 min):** a voz pede 12 vezes três ou quatro piscadas; depois pede para conversar em voz alta e para olhar a TV.
   Não pisque de propósito nessas duas partes. No fim, fotografe a tela.
3. **Só se uma regra passou:** **Contagem vendo TV (30 min)**. Assista à TV normalmente, sem piscar de propósito. Dá para encerrar, ver o
   parcial e continuar depois, sem fechar o Lab, recalibrar nem mudar a posição, o modo ou a resolução.

**PASSA** = 5 de 6 pedidos e nenhum falso. **NÃO VALE** = interrompido ou rosto visto em menos de 80% do tempo. Passar no teste de 3
minutos não prova a meta (até 1 falso por 10 min): só os 30 minutos sem falso provam; de 1 a 3, está na meta, sem prova; 4 ou mais, reprova.
Girar, sair do Lab ou apagar a tela encerra. Uma pessoa saudável não representa quem tem ELA ou olho seco.

## Benchmark de configurações (botão Benchmark, TK-039)
Celular no suporte, rosto a 40–50 cm, mesma luz do uso; anote se está no carregador. Escolha medir **10/20/30 s** (padrão 20)
e não mexa no celular até o fim. São 5 configurações em **ordem aleatória** (semente na tela e no CSV); cada uma abre a câmera
(mede o 1º resultado), aquece 5 s, mede e desliga a câmera por 10 s. Girar, sair do app ou apagar a tela **interrompe** e o
resultado diz "refaça".

O resultado traz fps, fração com rosto, p50/p95 por etapa (câmera, conversão, inferência, extração), PSS máximo, descartes e
erros, resolução recebida, delegado efetivo, temperatura da bateria no início e no fim, status térmico e headroom no fim.
Fotografe ou use **Exportar CSV** (cada linha repete a ficha do aparelho, para juntar CSVs de aparelhos diferentes).

## Sessão longa (botão Sessão longa, TK-041)
Escolha modo e resolução antes, na tela ao vivo. Rosto (ou rosto impresso/manequim) na frente da câmera, mesma luz; anote se
está no carregador. Registra **uma linha por minuto** até **Encerrar e salvar** (meta da F0: 4 h). Voltar (gesto) não encerra.
Depois, **Exportar última**. Se o app fechar sozinho, a próxima abertura do lab avisa, com o motivo quando o Android informa, e
marca o evento no arquivo; até 5 min finais se perdem nesse caso.

## Latência (botão Latência, TK-045)
Precisa de calibração na orientação atual (sem ela, aviso e o quadrado não troca). Um **2º celular filma em câmera lenta**
(240 fps) o rosto e o quadrado do topo juntos; a pessoa olha para os lados e volta ao centro. Ponta a ponta = do olho começar a
mexer até o quadrado trocar **branco ↔ preto**. O quadrado mostra também a letra da direção. Na tela, p50/p95 por etapa desde a
entrada ou **Zerar**, com `ESTOURO` em vermelho na etapa acima do orçamento. Fila e exibição = ponta a ponta do vídeo − soma das
etapas. **Exportar CSV**: uma linha por etapa, com condições e ficha; nada é gravado sem exportar.

## Voz (ícone "Lab F0 · Voz", TK-051)
1. Anote voz, tamanho do modelo, carga, 1ª inferência fria, PSS antes/depois e nº de threads (seletor 1/2/4).
2. **Voz do sistema:** a tela mostra o motor padrão (ex.: Google `com.google.android.tts`, Samsung `com.samsung.SMT`), a voz
   pt-BR **offline** escolhida (nome, qualidade, latência) ou por que ficou fora (só voz por internet/não baixada, ou sem
   português) e a **cadeia ativa** (ex.: `SISTEMA (offline) → EMBUTIDO → TEXTO+BIPE`). **Configurar voz do sistema** abre "Saída
   de texto para voz"; depois de mudar, **Verificar de novo**.
3. **Seletor de voz embutida:** `faber fp32` (como publicada, 63 MB, padrão), `faber int8`, `cadu int8`, `jeff int8`
   (≈ 18,7 MB cada). Fale a mesma frase nas quatro e anote o **RTF** de cada uma: perto de 1 ou acima = inviável.
4. **Falar**/**Parar** com o campo de texto ou as frases-padrão ("Sim", "Não", "Estou com dor", "Quero água", "Chame
   alguém"). Depois de cada fala: motor que falou e tentativas da cadeia, voz embutida usada, **1ª amostra audível** e total (da
   chamada, pela cadeia), síntese da 1ª frase e total, áudio, **RTF**, PSS antes/depois, fonemas (G2P) e fonemas fora do mapa da
   voz.
5. Repita com o interruptor **câmera + Face Landmarker ligados** (640×480, 30 fps; pede a câmera só aqui) para medir a voz sob
   carga. **Motor embutido** e **Voz do sistema** tiram o motor da cadeia para forçar o próximo.

**Exportar WAVs para o teste cego (TK-059):** escolha uma pasta **vazia** (os nomes se repetem a cada exportação). Saem as 5
frases-padrão em cada voz embutida e na voz do sistema (se houver voz offline), com nomes cegos embaralhados
(`amostra_01.wav`…) e a chave `chave_NAO_MOSTRAR_AOS_OUVINTES.csv` (arquivo; frase; motor, `embutida_piper_<id>` ou `sistema`;
RMS final em dBFS). Assim um só teste cego compara fp32 × int8 e faber × cadu × jeff × sistema.
