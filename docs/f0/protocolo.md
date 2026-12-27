# Protocolo de precisão de direção e de piscada (TK-010 · HU-005)

**Para que serve:** medir, do mesmo jeito em todo teste, quanto o app de laboratório (`:lab:f0`) acerta a direção do olhar e quantas piscadas longas falsas ele dispara. Os resultados alimentam os critérios de seguir/parar da Fase 0 (spec, seção 5):
- **Direção:** ≥ 95% de acerto, ≤ 2 s por seleção, nas 3 posturas, com e sem óculos, luz ~50 lux.
- **Piscada longa:** ≤ 1 acionamento falso a cada 10 min.

## 1. Quem e o quê
- **3 voluntários adultos saudáveis** (pelo menos 1 de óculos), códigos V1–V3. Cada um assina o termo (`termo_voluntario.md`).
- **Aparelho:** anote qual (Note10+, A56 ou Poco X6 Pro) e o modo (padrão ou leve). Resultado em aparelho médio/topo **não vale** como critério do E1: marque "não-E1". O modo leve aproxima um aparelho de entrada, mas não o substitui.
- **Material:** suporte firme (tripé ou braço articulado com trava; cordão de segurança quando o aparelho ficar acima do corpo), fita métrica, app gratuito de luxímetro (sempre o mesmo, no mesmo celular), cronômetro, ficha de registro em papel.
- **Brilho da tela** fixo (ex.: 70%) e anotado. Rotação automática ligada.

## 2. Condições
Testar tudo com tudo daria mais de 100 rodadas por pessoa. Por isso, partimos de uma **condição base** e mudamos **um fator por vez**. As rodadas G cobrem o critério de seguir/parar.

**Base:** 45 cm · ~300 lux · sentado · sem óculos.

| Rodada | Distância | Luz | Postura | Óculos |
| :--- | :--- | :--- | :--- | :--- |
| R1 base | 45 cm | ~300 lux | sentado | sem |
| R2 | **30 cm** | ~300 | sentado | sem |
| R3 | **60 cm** | ~300 | sentado | sem |
| R4 = G1 | 45 | **~50 lux** | sentado | sem |
| R5 | 45 | **contraluz** | sentado | sem |
| R6 = G2 | 45 | ~50 | **reclinado ~45°** | sem |
| R7 = G3 | 45 | ~50 | **deitado de lado** (só se seguro) | sem |
| R8 | repete R1 (efeito de cansaço ou aprendizado) | | | |
| R4o, R6o, R7o | só para quem usa óculos: G1–G3 **com óculos** | | | |

**Orientação (retrato × paisagem): ainda não decidida.** Faça **uma sessão em retrato e outra em paisagem**, com a mesma lista de rodadas. Alterne a ordem: V1 começa em retrato, V2 em paisagem, V3 em retrato. O app guarda a calibração por orientação.

**Como medir:**
- **Distância:** dos olhos até a tela, com fita.
- **Luz:** sensor do celular do luxímetro na altura do rosto, virado para o aparelho de teste. É uma medida aproximada: anote o valor lido.
- **~50 lux:** luz geral apagada, só um abajur longe.
- **Contraluz:** janela ou lâmpada forte **atrás** da cabeça, de frente para a câmera.
- **Aparelho:** levemente acima da linha dos olhos, centralizado no rosto.

## 3. Roteiro de uma sessão (≈ 30 min, só voluntário saudável)
1. Leia o termo junto com o voluntário. Combine o sinal de parar: dizer "parar" ou fechar os olhos 3 s.
2. Monte o suporte, meça distância e luz, anote na ficha.
3. **Calibrar:** botão *Calibrar*. Cabeça parada, olhar para cada ponto até ele sumir. Se aparecer **"Calibração incompleta (FRACO)"**, recalibre uma vez. Se repetir, escolha *Usar mesmo assim* e anote o lado fraco.
4. **Teste de acerto (20 alvos):** botão *Teste de acerto*. Olhar o ponto do centro; quando o alvo aparecer, levar o olhar até ele e voltar ao centro. A cabeça fica parada; não vale ajudar com a cabeça.
5. Na tela de resultado, **copie à mão** os números da seção 5. **Não tire foto da tela com o rosto na pré-visualização.**
6. Troque **um** fator (próxima rodada). Recalibre a cada rodada, porque a calibração vale para aquela posição.
7. **Pausas:** 1 min de olhos fechados ou olhando longe entre rodadas; 5 min a cada 10 min de teste.
8. Ao fim, pergunte só: "Algum desconforto?" (sim/não). Anote. A escala de cansaço 0–10 fica para os testes com o app pronto.

### Teste de piscada (quando o app de laboratório tiver essa tela)
1. Condição base, calibrado. **10 min** olhando a tela como num uso normal (o observador pode conversar). **Piscar normalmente.** Nunca peça para segurar a piscada.
2. Conte os **acionamentos falsos** que o app mostrar.
3. Depois, **10 piscadas longas intencionais** a pedido ("agora"), com intervalo de ~10 s. Conte os acertos.
4. Se der tempo, repita a ~50 lux e reclinado, onde a pálpebra tende a cobrir mais o olho.

## 4. Critérios de parada (qualquer um encerra na hora)
- O voluntário pede, sem precisar explicar.
- Ardor, lacrimejamento, olho vermelho, dor de cabeça, tontura ou desconforto no pescoço.
- Aparelho muito quente, aviso térmico do sistema ou suporte instável.
- Deitado de lado: aparelho sem trava ou sem cordão, ou qualquer coisa sobre o rosto ou o corpo.
- Mais de 3 rodadas seguidas com "SEM ROSTO" ou teste interrompido: pare e reveja a montagem.

## 5. O que se mede (só os agregados que o app mostra, anotados à mão)
O app **não grava** quadros, pontos do rosto nem séries; o registro é **manual**, em papel.
A gravação do Teste do olhar no Lab é só do dono do projeto, em si mesmo: **nunca com voluntário**.
- **Desempenho:** orientação, modo, resolução; fps; latência p50/p95 (ms).
- **Acerto** por variante (blendshapes e só íris): acertos/20 e acertos por direção (cima, baixo, esquerda, direita).
- **Erros** por direção e "lido como" (ex.: cima lido como baixo). Ajuda a explicar o "sempre acha que olho para baixo".
- **Tempo médio até acertar** (ms) e alvos descartados (centro instável).
- **Calibração:** lados FRACO, se houver.
- **Piscada:** falsos em 10 min; intencionais reconhecidas/10.
- **Observador:** distância, lux, brilho, postura, óculos, desconforto (s/n), interrupções.

## 6. Ficha de registro (uma linha por rodada)
**Voluntário:** V__ · **Óculos:** s/n · **Aparelho:** ______ · **Modo:** padrão/leve · **Orientação:** retrato/paisagem · **Brilho:** __% · **Data:** ____ · **E1:** não-E1

| Rodada | Dist. (cm) | Lux | Postura | Óculos | FRACO | fps | p50 | p95 | Acerto blend /20 | Acerto íris /20 | Erros (direção → lido como) | Tempo médio (ms) | Descartes | Desconforto | Obs. |
| :--- | :-: | :-: | :--- | :-: | :-: | :-: | :-: | :-: | :-: | :-: | :--- | :-: | :-: | :-: | :--- |
| R1 | | | | | | | | | | | | | | | |
| R2 | | | | | | | | | | | | | | | |
| R3 | | | | | | | | | | | | | | | |
| R4 G1 | | | | | | | | | | | | | | | |
| R5 | | | | | | | | | | | | | | | |
| R6 G2 | | | | | | | | | | | | | | | |
| R7 G3 | | | | | | | | | | | | | | | |
| R8 | | | | | | | | | | | | | | | |
| R4o/R6o/R7o | | | | | | | | | | | | | | | |

| Piscada | Lux | Postura | Falsos em 10 min | Intencionais /10 | Obs. |
| :--- | :-: | :--- | :-: | :-: | :--- |
| P1 base | | | | | |
| P2 | | | | | |

**Leitura do resultado:** o critério de direção vale para G1–G3 (e as versões com óculos), **em todas**, por variante. Some os acertos dos 3 voluntários por rodada (ex.: 57/60 = 95%). No repositório entra **só a tabela somada** por rodada e orientação, sem código de voluntário. A ficha em papel fica com o dono.

## 7. Limites honestos
- 3 voluntários saudáveis × 20 alvos é amostra pequena: 95% de 60 tentativas tem margem grande. Serve para seguir/parar, não para afirmar precisão.
- Não reflete cansaço, olho seco, ptose nem fixação instável de quem tem ELA. Isso só aparece no campo, com CEP.
- Os números não podem virar alegação de precisão em loja, site ou guia (RS-12).
