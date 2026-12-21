# Componentes de terceiros

Registre aqui **toda** dependência que entra em um binário ou arquivo copiado de outro projeto
(regra de AGENTS.md §3). Itens proibidos estão em AGENTS.md §3.

## Dependências em binário

| Componente | Versão | Licença | Onde é usado | NOTICE copiado? |
| :--- | :--- | :--- | :--- | :--- |
| Kotlin stdlib | 2.5.0 | Apache-2.0 | todos os módulos | n/a |
| kotlinx-io | 0.9.3 | Apache-2.0 | `:core`, `:g2p` | n/a |
| kotlinx-datetime | 0.9.0 | Apache-2.0 | `:core` | n/a |
| kotlinx-coroutines-core | 1.11.0 | Apache-2.0 | `:core` (portas: `Flow`, `CoroutineDispatcher`) e dependentes | n/a |
| AndroidX Compose (BOM) | 2026.12.00 | Apache-2.0 | `:lab:f0` | n/a |
| AndroidX Activity Compose | 1.13.1 | Apache-2.0 | `:lab:f0` | n/a |

## Arquivos copiados de outros projetos

| Arquivo no repositório | Origem (projeto, caminho, commit) | Licença | Modificado? |
| :--- | :--- | :--- | :--- |
| — | — | — | — |

## Dados e modelos (arquivos separados)

| Arquivo | Origem | Licença | Atribuição |
| :--- | :--- | :--- | :--- |
| — | — | — | — |

## Apenas em build/teste (fora do binário)

| Componente | Versão | Licença |
| :--- | :--- | :--- |
| Gradle | 9.8.1 | Apache-2.0 |
| Android Gradle Plugin | 9.4.0 | Apache-2.0 |
| kotlin-test | 2.5.0 | Apache-2.0 |
| kotlinx-coroutines-test | 1.11.0 | Apache-2.0 |
