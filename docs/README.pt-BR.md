# Galaxy Reload

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [**Português (Brasil)**](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

O Galaxy Reload recarrega apenas o SystemUI enquanto a tela está ligada e o dispositivo está desbloqueado. O hook Vector integrado ao aplicativo preserva a sessão desbloqueada sem alterar credenciais ou configurações de bloqueio.

## Requisitos

- Um Galaxy com root executando Android 16 (API 36) ou superior (`arm64-v8a`, `minSdk = 36`, `targetSdk = 37`). Use a conta de proprietário do Android.
- Uma compilação do SystemUI que passe nas verificações estruturais das classes, métodos e campos necessários.
- Vector com suporte à libxposed API 102.

Após uma atualização do sistema, o Galaxy Reload usa DexKit e verificações em tempo de execução para identificar dinamicamente o código da tela de bloqueio necessário para preservar a sessão desbloqueada, armazenando em cache o resultado da verificação de compatibilidade do SystemUI.

## Instalação e uso

1. Instale o APK de lançamento assinado pelo [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) ou [Releases](https://github.com/OneUI-Mods/galaxy-reload/releases). Para atualizar, instale um APK com a mesma assinatura por cima do app existente.
2. Ative o Galaxy Reload no Vector e adicione o SystemUI ao escopo.
3. Ligue a tela, desbloqueie o aparelho e toque em **Verificar acesso root** na aba **Recarregar** do Galaxy Reload, concedendo permissão no gerenciador de root.
4. Confira a compatibilidade e toque em **Recarregar SystemUI**.

Em um recarregamento normal, o Galaxy Reload recusa manter a sessão desbloqueada se o aparelho estiver bloqueado, com a tela desligada ou exigindo autenticação forte (ou se qualquer dessas condições ocorrer durante o processo). Se a transferência falhar, desbloqueie manualmente.

## Proteção contra falhas do SystemUI

A proteção compartilhada contra falhas baseada no `xposed-runtime-kit` pausa automaticamente os hooks após **3 incidentes em 120 segundos**, contabilizando falhas do SystemUI e travamentos em primeiro plano (ANR). Recarregamentos intencionais feitos pelo Galaxy Reload não contam. O módulo também usa o `InlineDeoptimizer` compartilhado para evitar perda de hooks por inlining do ART.

Na aba **Recarregar**, toque em **Verificar status da proteção** para conferir se os hooks estão pausados. Para retomar, toque em **Redefinir status da proteção** e recarregue o SystemUI. Atualizar o módulo, o SystemUI ou o sistema também limpa a pausa automaticamente na próxima inicialização do SystemUI.

## Uso por linha de comando

Na aba **Comandos**, toque em **Preparar comando** para criar `/data/local/tmp/galaxy-reload`. O comando referencia o APK instalado, continuando a funcionar após atualizações com a mesma assinatura.

Exemplo para verificar prontidão como root via ADB (para outras operações, substitua o `check` final por um comando da tabela):

```sh
adb shell "su -c '/data/local/tmp/galaxy-reload check'"
```

| Comando | Ação |
| --- | --- |
| `check` | Verifica se um recarregamento normal é possível sem recarregar o SystemUI. |
| `reload` | Executa as mesmas verificações do app e recarrega o SystemUI preservando a sessão desbloqueada. |
| `reload-locked` | Recarrega o SystemUI mantendo a tela de bloqueio, sem criar solicitação de desbloqueio. |
| `guard-status` | Retorna `GUARD_OK` somente quando o monitoramento e os hooks são confirmados no processo atual do SystemUI. |
| `reset-guard` | Limpa o histórico de falhas e remove qualquer pausa. O monitoramento ativo continua; hooks pausados retomam ao recarregar o SystemUI. |

`SETUP` no `check` confirma apenas a estrutura do APK. Se `reload` exceder o tempo limite de 10 segundos, `RELOAD_TIMEOUT` indica que o novo processo do SystemUI não pôde ser confirmado, e `UNLOCK_NEEDED` indica que o novo processo iniciou mas a transferência do desbloqueio não foi concluída (desbloqueie manualmente).

`reload-locked` exige que o proprietário do Android tenha se autenticado ao menos uma vez desde a inicialização, com a tela ligada e o aparelho bloqueado. Se a operação for recusada, verifique o motivo exibido antes de tentar novamente.

## Aparência e visualizador de licenças

O aplicativo suporta temas claro e escuro do Material 3. Na aba **Sobre**, ative ou desative **Material You** para usar cores dinâmicas do papel de parede; quando desativado ou indisponível, o tema azul padrão é aplicado.

Abra **Licenças de código aberto** na aba **Sobre** para pesquisar por biblioteca ou licença e copiar o texto completo em uma interface unificada em tela cheia.

## Idiomas suportados

O aplicativo oferece suporte a todos os 10 idiomas abaixo:

- 日本語 / English / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

No Android 13 ou superior, é possível definir um idioma específico para o app em **Configurações → Aplicativos → Idiomas dos apps** (`android:localeConfig`).

## Tamanho do APK e uso de memória

O hook permanece ativo somente no processo principal do SystemUI, desconectando-se imediatamente de processos auxiliares, como os de captura de tela.

O APK de lançamento usa R8 para reduzir código DEX e recursos e inclui apenas bibliotecas nativas `arm64-v8a` e os 10 idiomas suportados, reduzindo o tamanho do APK e a memória ocupada pelo DEX residente no SystemUI.

## Compatibilidade de texto

A busca de licenças e a exibição de versões mantêm o tratamento compatível com versões anteriores para caracteres de espaço especiais.

## Desenvolvimento e licenças

- Consulte o [guia do desenvolvedor (japonês)](development.md) e o [ambiente de compilação](build-environment.md) para instruções de compilação, arquitetura e verificação.
- Relate problemas em [Issues](https://github.com/OneUI-Mods/galaxy-reload/issues) informando modelo do dispositivo, versões do sistema e do app alvo e passos para reproduzir.
- Veja [LICENSE](../LICENSE) para a licença do aplicativo e os avisos de terceiros no app ou no pacote para as dependências.

O Galaxy Reload não é um aplicativo oficial da Samsung.

[Catálogo de apps OneUI Mods](https://github.com/OneUI-Mods)

## Apoie o desenvolvimento

Se este projeto é útil para você, considere apoiar meu trabalho pelo [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Apoie o desenvolvimento](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
