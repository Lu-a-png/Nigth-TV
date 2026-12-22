# Registro de versões — Night TV

## 0.3.53

- Motor de reprodução atualizado: core 1.0.73 e libmpv 2026.12.1, a base nova do OwnTV original, mantendo ExoPlayer + mpv e todas as funções.
- Arquivo M3U local que não abre mais mostra o erro certo ("arquivo não abriu, escolha de novo"), mesmo sem conexão — antes dizia "sem conexão".
- Suíte de testes do aplicativo alinhada e completa: 309/309 verdes.

## 0.3.25

- Toque nas configurações do celular corrigido: seletores abrem com as opções visíveis, steppers e segmentados respondem ao toque e diálogos fecham tocando em volta ou no X.
- Importação de arquivo M3U local no celular: cartão "Arquivo local" ao adicionar lista, seletor de arquivos do aparelho e tipo Geral/canais/filmes/séries no mesmo fluxo.

## 0.3.24

- Diálogos do player no celular fecham tocando em volta, no X ou no Voltar.

## 0.3.23

- Menu de celular em largura total com ícones coloridos e Ajustes organizado em grade de cartões iguais.

## 0.3.22

- Todas as telas de celular no Estilo celular: player com opções no toque, lista com categorias, busca, página do jogo, guia, configurações, listas, ajustes, histórico, detalhe, perfil/PIN e gravações.

## 0.3.21

- Player de celular com toque: tocar mostra controles, tocar de novo esconde. Favoritos com tela própria no Estilo celular, abas Canais/Filmes/Séries.

## 0.3.20

- Correção das telas de celular: largura total sem a faixa do menu de TV, sem chips/relógio sobre o título, prévia tocando e TV ao vivo abrindo em Todos os canais.

## 0.3.19

- Telas de celular no layout Estilo celular: TV ao vivo e Esportes com chips e prévia, Filmes e Séries com abas e pôsteres grandes. TV e demais layouts intactos.

## 0.3.18

- Personalização no celular na escala certa, com Estilo celular como opção de layout ao lado de Foco IPTV, Minimalista e Lateral. Padrão no celular é Estilo celular; na TV, Foco IPTV.

## 0.3.17

- Ícones de verdade no launcher de celular: televisão, bola, pipoca, telinha, lupa e casa/coração/lista/engrenagem na barra inferior.

## 0.3.16

- Compatibilidade com celular, etapa 1: launcher em pé com desenho moderno (saudação, busca, continuar assistindo, atalhos, canais recentes e barra inferior). TV e paisagem continuam como sempre.

## 0.3.15

- Primeira build release definitiva: código minificado e otimizado (R8), APK de 94 MB para 68 MB, abertura e navegação mais rápidas, principalmente em aparelho fraco. Mesma assinatura, atualiza por cima.

## 0.3.14

- Aparelhos fracos (menos de 2 GB de RAM): cache de imagem menor e sem crossfade pela RAM total do aparelho, blur do fundo desligado automaticamente e métricas do launcher mais espaçadas. Nenhuma função removida.

## 0.3.13

- Card de atualização no launcher: quando há versão nova, aparece na tela inicial com Atualizar agora / Depois e progresso do download.
- Título dos blocos do Foco IPTV menor, sem cortar Esportes/Adicionar em telas estreitas.

## 0.3.12

- Listas de reprodução: tocar numa lista abre menu com Atualizar, Editar, Info, Limpar nomes e Excluir (antes as ações ficavam escondidas no painel lateral do controle remoto).

## 0.3.11

- Busca unificada com agrupamento (melhoria 2): canais de mesmo nome viram uma linha só com o número de fontes, expansível pra escolher a fonte (disponível antes de quarentena); filmes agrupam por título+ano; séries só agrupam se temporadas e episódios forem iguais e conhecidos.

## 0.3.10

- Verificação de atualizações ao iniciar funcionando novamente.

## 0.3.9

- Validação automática de fontes por amostragem; logos do lobo em várias cores; marca Night TV na tela antiga.

## 0.3.8

- Quarentena de fontes com estado, motivo, reteste e remoção manual; correção do segurar OK em Imagem.

## 0.3.7

- Apaga o APK da atualização após instalar; modo Lateral sem logo duplicada.

## 0.3.6

- Perfil da lista padrão ativo automaticamente; escolha liga/desliga lembrada.

## 0.3.5

- Lista padrão sem duplicar perfil.

## 0.3.4

- Primeira Release no GitHub (NightTV.apk, nome fixo); atualização dentro do app; opções de imagem na categoria Imagem.

## 0.3.3

- Sobre com identidade Night TV (QR do grupo original mantido como crédito); Configurações rolável por toque; descrições nas opções novas.

## 0.3.2

- Atualizador apontando para este repositório; assinatura definitiva.

## 0.3.1

- Opções novas visíveis no Rápido; lista padrão de canais do GitHub com interruptor no Personalizar.

## 0.3.0

- Esportes no modo Minimalista; modo Lateral sem comandos duplicados; Configurações › Rápido abre com "Voltar ao início do Night TV" e as opções novas no topo. Código interno de versão passa a subir a cada atualização (0.3.0 = 100300) para o aparelho aceitar atualizar por cima.

## 0.2.9

- Upscale experimental (Desligado/Cinema/Animação, shader no motor mpv); nivelamento de volume, modo noturno (áudio), desentrelaçar canais 1080i e tone mapping HDR em Configurações › Rápido; Lateral rolável com Personalizar/DNS/Wi-Fi/Otimizar/Loja sempre visíveis; faixa ultra-leve para aparelhos de ~500 MB de RAM mantendo todas as funções.

## 0.2.7

- Removido o modo Grade de aplicativos (fechava o app e impedia reentrar); aparelhos presos nele voltam ao Foco IPTV sem apagar dados.

## 0.2.6

- Atalhos abrem exatamente o que nomeiam (TV ao vivo/Filmes/Séries); bloco IPTV dos Favoritos abre só o menu TV ao vivo/Filmes/Séries; fileira renomeada para "Canais recentes"; CPU real no cabeçalho.

## 0.2.5

- Atalho Esportes na tela inicial; menu antigo da base nunca aparece ao entrar pelo launcher; launcher recarrega listas/canais ao voltar do player; aviso de atualização do projeto original desligado.

## 0.2.4

- Voltar do player retorna direto ao launcher Night TV; nome Night TV nas telas; categorias à esquerda lado a lado com canais, prévia no canto superior direito e EPG abaixo (TV ao vivo, Filmes e Séries).

## 0.2.3

- Correção do fechamento ao abrir canais/atalhos (logo em formato que o player não aceitava).

## 0.2.2

- Marca Night TV nas telas do player; canais recentes com reserva das listas; ícones e nomes reais dos apps; RAM com decimal.

## 0.2.1

- Atalhos do launcher abrem o player corretamente; fileira de canais; ações alcançáveis no Minimalista.

## 0.2.0

- Primeira versão: launcher Night TV com identidade do lobo azul, layouts Foco IPTV/Minimalista/Lateral, fundo trocável, canais de mesmo nome agrupados com fontes e troca automática, tipos de lista (Geral/Só canais/Só filmes/Só séries) trabalhando juntas, DNS real e controle de RAM.

