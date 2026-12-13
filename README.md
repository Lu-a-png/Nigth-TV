<p align="center">
  <img src="OwnTV/app/src/main/res/drawable-nodpi/night_logo.png" alt="Night TV" width="180">
</p>

<h1 align="center">Night TV</h1>

<p align="center">
  <sub>Launcher + player IPTV para Android TV — rápido, moderno e pensado para o controle remoto</sub>
</p>

<p align="center">
  <img alt="Plataforma" src="https://img.shields.io/badge/plataforma-Android%20TV-3DDC84?logo=android&logoColor=white">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.4.20-7F52FF?logo=kotlin&logoColor=white">
  <img alt="Compose for TV" src="https://img.shields.io/badge/Jetpack%20Compose-for%20TV-4285F4?logo=jetpackcompose&logoColor=white">
  <img alt="Player" src="https://img.shields.io/badge/motores-libmpv%20%2B%20ExoPlayer-FB8C00">
  <img alt="Licença" src="https://img.shields.io/badge/licen%C3%A7a-GPLv3-blue">
</p>

---

## 🙏 Créditos e um pedido de desculpas

O Night TV é um trabalho derivado do **[OwnTV](https://github.com/ahXN00/OwnTV)** e dos módulos
**[OwnTV_Core](https://github.com/ahXN00/OwnTV_Core)**, criados por
**[ahXN00](https://github.com/ahXN00)** e contribuidores. Todo o player, a sincronização de listas,
o EPG, os motores de reprodução e a base do aplicativo são obra deles. Os READMEs originais foram
mantidos neste repositório em [`OwnTV/README.md`](OwnTV/README.md) e
[`OwnTV_Core/README.md`](OwnTV_Core/README.md).

> **Eu errei:** em vez de fazer um *fork* pelo GitHub, como deveria, criei um repositório novo e
> subi o código modificado aqui. Isso quebra a ligação automática com o projeto original (histórico,
> créditos de fork e sincronização com o upstream). Peço desculpas ao autor e aos contribuidores do
> OwnTV — a intenção nunca foi apagar a autoria de ninguém. Este aviso, os links acima e os READMEs
> originais ficam aqui para deixar claro de quem é o trabalho de base. Se o autor preferir, posso
> refazer isto como um fork de verdade.

O OwnTV e o OwnTV_Core são **GPLv3**; o Night TV também é distribuído sob a **GPLv3**, mantendo os
avisos e licenças originais (arquivos `LICENSE` em `OwnTV/` e `OwnTV_Core/`).

---

## O que é o Night TV

Um player IPTV nativo para **Android TV** com um **launcher próprio** na frente: ao abrir o app,
você cai na tela inicial do Night TV (identidade do lobo azul) e dela entra no player. Ele roda
**dois motores de reprodução** — libmpv (FFmpeg) para máxima compatibilidade e ExoPlayer (Media3)
para TV ao vivo quase instantânea — e é **só um player**: você traz sua própria conta **Xtream**,
lista **M3U** (URL ou arquivo local) ou portal **Stalker/Ministra**.

> ⚠️ O Night TV **não** inclui canais, listas, assinaturas nem streams. Você é responsável pelas
> fontes que adicionar.

Código aberto, GPLv3, **somente Android TV** — launcher leanback, navegação por D-pad em primeiro
lugar. O identificador do app é `br.com.nighttv.launcher`, separado do OwnTV oficial
(`tv.own.owntv`), então os dois podem coexistir no mesmo aparelho.

---

## 🌙 O que foi melhorado e alterado no Night TV

### Launcher e entrada do app
- Abrir o app normalmente cai primeiro no **Night Launcher**; os atalhos de IPTV abrem o player e o
  **Voltar** retorna ao launcher, sem loops de redirecionamento.
- Registro **HOME** mantido como complemento: dá para definir o Night TV como tela inicial do
  aparelho.
- **Logo e fundo do lobo azul** (lua cheia) como identidade padrão: ícone, banner da TV, splash e
  fundo do launcher e da home do player.
- Layout padrão **Foco IPTV** (TV ao vivo, Filmes, Séries e Adicionar lista em destaque, favoritos e
  apps instalados), com alternativas **Grade de apps**, **Minimalista** e **Lateral**.
- Favoritos de apps persistidos, biblioteca de aplicativos, relógio/data, indicadores de RAM/CPU e
  atalhos para Personalizar, DNS, Wi-Fi, Otimizar, Loja e Ajustes.

### Personalização
- Acessível no launcher **e** em Ajustes → Personalização Night TV (ninguém fica preso fora dela).
- **Layout** trocável a qualquer momento.
- **Fundo** trocável: Night Wolf (padrão), imagem própria da galeria (copiada para o armazenamento
  interno do app), gradiente azul ou preto, com restaurar padrão.
- **Escurecimento** e **desfoque** ajustáveis.
- **Alcance** do fundo: só launcher, launcher + home do IPTV ou o app todo.
- Opções de abrir com o launcher, mostrar/ocultar indicadores RAM/CPU, **perfil de RAM** e
  **perfil de qualidade/estabilidade**. Tudo persiste entre aberturas.

### Tipos de lista
Ao adicionar uma fonte (Xtream, Stalker **e** M3U), o usuário escolhe o que a lista realmente tem:
- **Geral — Canais + Filmes + Séries** (padrão; é a resposta de quem não sabe);
- **Só canais**;
- **Só filmes**;
- **Só séries**;
- **Personalizado** (cada seção em Agora / Depois / Desligado).

Seções desligadas **não sincronizam nem aparecem**, economizando tempo, armazenamento e RAM, sem
apagar cache nem dados do usuário. No M3U, as entradas das seções desligadas são puladas já na
leitura do arquivo. O cartão de cada lista mostra o **selo do tipo** (Geral, Canais, Filmes, Séries
ou Personalizado).

### Canais agrupados e fontes
- Canais de mesmo nome em qualidades, categorias ou listas diferentes — por exemplo **SBT**,
  **SBT HD** e **BR| SBT FHD** — aparecem **uma vez só** nas listas e na ordem do CH+/CH−.
- Os gêmeos viram **fontes de troca rápida** no player (**Fonte 1, Fonte 2…**), mostrando qualidade,
  lista e categoria, com a fonte atual marcada.
- **Troca automática de fonte**: se a fonte falhar de vez (depois das tentativas internas
  ExoPlayer/mpv/HLS/TS do OwnTV), o app tenta a próxima fonte do mesmo canal e avisa na tela
  (“Fonte 1 falhou, tentando Fonte 2”), parando quando todas falharem.
- O app **aprende** quais fontes funcionam (sucessos, falhas e última fonte boa de cada canal) e
  ordena as fontes por estabilidade real e pelo perfil de qualidade — uma fonte 720p estável passa
  na frente de uma 4K que vive caindo.
- Feeds regionais (**SBT SP × SBT RJ**) e países conflitantes (**ES| DAZN 1 × AR| DAZN 1**) **não**
  são fundidos. O agrupamento é só de apresentação: nenhuma linha do banco de dados é apagada ou
  mesclada.

### Qualidade, estabilidade, DNS e RAM
- Reaproveita a escada de recuperação do OwnTV (ExoPlayer/mpv × HLS/TS com orçamento de tempo e
  watchdog) e adiciona a troca de fonte como degrau seguinte.
- **Perfis de qualidade**: Automático, Qualidade máxima, Equilibrado, Estabilidade e Economia de
  dados, influenciando a ordem das fontes.
- O atalho **DNS** do launcher abre a **tela real de DNS** do player (DNS personalizado e
  DNS-over-HTTPS, com presets), e o teste de resolução usa o **host da lista do usuário**.
  Limite conhecido: o DNS personalizado afeta o tráfego OkHttp/ExoPlayer (sincronização, EPG,
  imagens e streams ExoPlayer); o motor **mpv** usa o resolvedor do sistema.
- **Perfis de RAM** (Automático, Leve, Equilibrado, Qualidade) dimensionam os caches de imagem; o
  perfil Leve também desliga o desfoque do fundo. O botão **Otimizar** limpa os caches do próprio
  Night TV. Nenhum app comum pode forçar o fechamento de outros apps nem reservar RAM do sistema —
  o controle é sobre o consumo do próprio Night TV.

### Outras mudanças
- Versão do fork **0.2.0**, nome **Night TV** em todos os idiomas, textos novos em português e
  inglês.
- Correções de empacotamento para compilar o fork (recursos duplicados de bibliotecas KMP).

---

## ✨ Recursos herdados do OwnTV

Resumo do que já vinha do projeto original (detalhes no
[README do OwnTV](OwnTV/README.md)):

### 🎬 Reprodução
- **Dois motores** — mpv para compatibilidade, ExoPlayer para TV ao vivo instantânea, com fallback
  automático e preferência por canal
- **4K HDR**, ajuste automático de taxa de quadros, áudio surround com rede de segurança estéreo,
  volume até 150%
- **Legendas** de texto, imagem e closed captions, com busca no OpenSubtitles e arquivos locais
- Pular abertura, recapitulação, créditos e prévia em filmes e séries
- Continuar assistindo, próximo episódio automático, mini-player/PiP, modo só áudio, informações do
  stream ao vivo e registro de erros exportável

### 🧭 Navegação
- **Home** com Continuar Assistindo e Em Alta (TMDB cruzado com o que sua lista realmente tem)
- TV ao vivo · Filmes · Séries · Downloads · Guia, com favoritos, histórico e busca
- **Várias listas** ao mesmo tempo, com rótulos da fonte onde poderia haver confusão
- Renomear, ocultar, reordenar e combinar categorias
- Pôsteres, sinopses, elenco e trailers do **TMDB** em 40 idiomas

### 📥 Fontes e EPG
- **Xtream**, **M3U** e **Stalker/Ministra** — adicione pelo celular via Wi-Fi (QR + PIN)
- EPG/XMLTV, catch-up/arquivo, gravação, multiview e perfis de usuário

---

## 🛠️ Como compilar

Extraia `OwnTV/` e `OwnTV_Core/` lado a lado. Requisitos: **JDK 25**, **Android SDK Platform 37**,
**Build Tools 37.0.0** e Gradle via wrapper. Configure `ANDROID_HOME`/`ANDROID_SDK_ROOT`, aceite as
licenças do SDK e, no diretório `OwnTV`, execute:

```bash
./gradlew :app:assembleStandardDebug -Powntv.corePath=../OwnTV_Core
```

APK gerado: `OwnTV/app/build/outputs/apk/standard/debug/app-standard-debug.apk`.

O APK de debug é assinado com a chave de depuração do Android e serve para sideload/teste em TV Box;
não é um APK de release para a Play Store. Como o fork tem package ID próprio, atualizações do
OwnTV oficial não são atualizações do Night TV. Mais detalhes em
[`BUILD-AND-LICENSE.md`](BUILD-AND-LICENSE.md).


---

## 📝 Registro de versões

- **0.3.0** — Esportes no modo Minimalista; modo Lateral sem comandos duplicados; Configurações › Rápido abre com "Voltar ao início do Night TV" e as opções novas no topo. Código interno de versão passa a subir a cada atualização (0.3.0 = 100300) para o aparelho aceitar atualizar por cima.
- **0.3.1** — Opções novas visíveis no Rápido; lista padrão de canais do GitHub com interruptor no Personalizar.
- **0.3.2** — Atualizador apontando para este repositório; assinatura definitiva.
- **0.3.3** — Sobre com identidade Night TV (QR do grupo original mantido como crédito); Configurações rolável por toque; descrições nas opções novas.
- **0.3.4** — Primeira Release no GitHub (NightTV.apk, nome fixo); atualização dentro do app; opções de imagem na categoria Imagem.
- **0.3.5** — Lista padrão sem duplicar perfil.
- **0.3.6** — Perfil da lista padrão ativo automaticamente; escolha liga/desliga lembrada.
- **0.3.7** — Apaga o APK da atualização após instalar; modo Lateral sem logo duplicada.
- **0.3.8** — Quarentena de fontes com estado, motivo, reteste e remoção manual; correção do segurar OK em Imagem.
- **0.3.9** — Validação automática de fontes por amostragem; logos do lobo em várias cores; marca Night TV na tela antiga.
- **0.2.9** — Upscale experimental (Desligado/Cinema/Animação, shader no motor mpv); nivelamento de volume, modo noturno (áudio), desentrelaçar canais 1080i e tone mapping HDR em Configurações › Rápido; Lateral rolável com Personalizar/DNS/Wi-Fi/Otimizar/Loja sempre visíveis; faixa ultra-leve para aparelhos de ~500 MB de RAM mantendo todas as funções.
- **0.2.7** — Removido o modo Grade de aplicativos (fechava o app e impedia reentrar); aparelhos presos nele voltam ao Foco IPTV sem apagar dados.
- **0.2.6** — Atalhos abrem exatamente o que nomeiam (TV ao vivo/Filmes/Séries); bloco IPTV dos Favoritos abre só o menu TV ao vivo/Filmes/Séries; fileira renomeada para "Canais recentes"; CPU real no cabeçalho.
- **0.2.5** — Atalho Esportes na tela inicial; menu antigo da base nunca aparece ao entrar pelo launcher; launcher recarrega listas/canais ao voltar do player; aviso de atualização do projeto original desligado.
- **0.2.4** — Voltar do player retorna direto ao launcher Night TV; nome Night TV nas telas; categorias à esquerda lado a lado com canais, prévia no canto superior direito e EPG abaixo (TV ao vivo, Filmes e Séries).
- **0.2.3** — Correção do fechamento ao abrir canais/atalhos (logo em formato que o player não aceitava).
- **0.2.2** — Marca Night TV nas telas do player; canais recentes com reserva das listas; ícones e nomes reais dos apps; RAM com decimal.
- **0.2.1** — Atalhos do launcher abrem o player corretamente; fileira de canais; ações alcançáveis no Minimalista.
- **0.2.0** — Primeira versão: launcher Night TV com identidade do lobo azul, layouts Foco IPTV/Minimalista/Lateral, fundo trocável, canais de mesmo nome agrupados com fontes e troca automática, tipos de lista (Geral/Só canais/Só filmes/Só séries) trabalhando juntas, DNS real e controle de RAM.

## 🤝 Contribuindo

Correções e melhorias são bem-vindas. Para o player em si, considere contribuir também com o
[OwnTV original](https://github.com/ahXN00/OwnTV) — é lá que a base vive.

## ⚖️ Legal

O Night TV é apenas um player. Ele não fornece, hospeda nem indica conteúdo, canais ou listas. Use
somente fontes que você tem o direito de acessar.

## 📄 Licença

GPLv3 — veja [`OwnTV/LICENSE`](OwnTV/LICENSE) e [`OwnTV_Core/LICENSE`](OwnTV_Core/LICENSE).
Trabalho derivado de [OwnTV](https://github.com/ahXN00/OwnTV) e
[OwnTV_Core](https://github.com/ahXN00/OwnTV_Core), de ahXN00 e contribuidores.
