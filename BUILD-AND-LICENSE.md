# Night TV Launcher + OwnTV — instruções

Este app combina um launcher HOME para Android TV com o player IPTV OwnTV. O identificador Android desta derivação é `br.com.nighttv.launcher` (rótulo: Night TV), separado do identificador oficial OwnTV `tv.own.owntv`, para permitir instalação lado a lado. A personalização deste projeto adiciona a home em tema azul/ciano, favoritos de apps persistidos, biblioteca de aplicativos, escolha de wallpaper local persistida e atalhos para o player, DNS e ajustes do sistema.

## Playlist e player

O atalho **Adicionar lista** abre o player OwnTV. Dentro dele é possível cadastrar fontes IPTV por URL M3U/M3U8 ou Xtream Codes; os recursos do player também incluem EPG/XMLTV. O app não inclui canais nem listas.

O OwnTV já tem configuração de DNS personalizado para o tráfego do próprio player (incluindo DoH e teste de conectividade). O atalho **DNS** abre a tela real de DNS do OwnTV (DNS personalizado/DoH com teste de resolução contra o host da lista do usuário). Limite conhecido: o DNS personalizado afeta o tráfego OkHttp/ExoPlayer; o motor mpv usa o resolvedor do sistema.

O launcher exibe uso de RAM, uma amostra de CPU e a temperatura quando o dispositivo permite ler o sensor. O Android administra os processos de terceiros; o botão **Otimizar** não tenta encerrá-los à força. A base do player utiliza listas paginadas/limitadas, parsing assíncrono e reconexão para reduzir pressão de memória e interrupções.

A versão visível do fork é `0.2.0`; o código de versão de debug permanece alto para evitar que o mecanismo de atualização herdado ofereça por engano um APK do OwnTV oficial.

## Como reconstruir

Extraia `OwnTV/` e `OwnTV_Core/` lado a lado. Requisitos: JDK 25, Android SDK Platform 37, Build Tools 37.0.0 e Gradle via wrapper. Configure `ANDROID_HOME`/`ANDROID_SDK_ROOT` e aceite as licenças do Android SDK; então, no diretório `OwnTV`, execute:

```bash
./gradlew :app:assembleStandardDebug -Powntv.corePath=../OwnTV_Core
```

APK gerado: `OwnTV/app/build/outputs/apk/standard/debug/app-standard-debug.apk`.

O APK entregue é de **debug**, assinado com a chave de depuração Android e adequado para sideload/teste em TV Box; não é um APK de release para publicação na Play Store. Como o fork tem package ID próprio, atualizações do app oficial OwnTV não são atualizações deste Night TV. Não foi possível executar teste visual em uma TV física/emulador neste ambiente.

## Licença e atribuição

Este trabalho deriva de [OwnTV](https://github.com/ahXN00/OwnTV) e usa os módulos [OwnTV_Core](https://github.com/ahXN00/OwnTV_Core). Ambos são GPLv3; a redistribuição de versões derivadas deve cumprir GPLv3, manter os avisos/licenças e disponibilizar o código-fonte correspondente. Consulte os arquivos `LICENSE` nos dois diretórios incluídos.


## Night TV 0.2.0 — o que mudou

- Abrir o app normalmente cai primeiro no **Night Launcher** (layout padrão **Foco IPTV**; também Grade de apps, Minimalista e Lateral), com logo/fundo do lobo azul como identidade padrão. O registro HOME continua como complemento para usar o Night TV como tela inicial do aparelho.
- **Personalização** acessível no launcher e em Ajustes → Personalização Night TV: layout, fundo (Night Wolf, imagem própria, gradiente azul, preto), escurecimento, desfoque, alcance (só launcher / launcher + home IPTV / app todo), abrir com o launcher, indicadores RAM/CPU, perfil de RAM e perfil de qualidade/estabilidade.
- **Tipos de lista** ao adicionar fonte (Xtream, Stalker e M3U): Geral (Canais + Filmes + Séries, padrão), Só canais, Só filmes, Só séries ou Personalizado. Seções desligadas não sincronizam nem aparecem, sem apagar cache/dados guardados. O cartão da lista mostra o selo do tipo.
- **Canais de mesmo nome agrupados**: SBT, SBT HD e BR| SBT FHD aparecem uma vez nas listas e no CH+/CH−; os gêmeos viram fontes de troca rápida no player (Fonte 1, Fonte 2…). Se a fonte falhar de vez (depois das tentativas internas ExoPlayer/mpv/HLS/TS), o app tenta a próxima fonte automaticamente, aprendendo quais fontes funcionam. Feeds regionais (SBT SP × SBT RJ) e países conflitantes não se fundem.
- Perfil de RAM dimensiona os caches de imagem; o perfil Leve também desliga o desfoque do fundo. Nenhum app comum pode forçar o fechamento de outros apps nem reservar RAM do sistema — o controle é sobre o próprio Night TV.
