# Política de segurança

## Versões suportadas

O projeto está em fase inicial (Fase 0). Ainda não há versão publicada; correções de segurança são feitas na branch `main`.

## Como relatar uma vulnerabilidade

**Não abra uma issue pública** para problemas de segurança ou privacidade.

Use o relato privado do GitHub: aba **Security** → **Report a vulnerability** neste repositório. Inclua:

- o que acontece e o impacto;
- passos para reproduzir;
- versão ou commit afetado.

Você deve receber uma resposta inicial em até 14 dias. Por ser um projeto mantido por voluntários, os prazos de correção podem variar.

## Escopo de especial atenção

- Qualquer forma de o app acessar a internet ou gravar imagens da câmera, pontos do rosto ou dados de olhar em disco.
  Única exceção: o app de laboratório `:lab:f0` (nunca publicado), no Teste do olhar, quando o dono do projeto escolhe gravar o próprio teste
  ([`AGENTS.md`](AGENTS.md) §1). Essa gravação sair do Lab por outro caminho, conter foto ou chegar ao app é falha.
- Dependências com licença incompatível ou código de terceiros sem atribuição.
- Falhas que deixem a pessoa sem conseguir se comunicar (voz muda, toque bloqueado, campainha que não toca).

Este software não é um dispositivo médico; veja o aviso no [README](README.md).
