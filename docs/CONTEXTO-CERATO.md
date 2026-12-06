# Cerato OS: contexto do projeto

Este documento junta tudo o que importa da conversa em que a **Argo OS** foi feita (sessão
"Launcher personalizado York K1000", 5/12/2026) e o que muda para o novo carro. Serve para
continuar o trabalho em qualquer sessão nova sem perder o histórico.

## 1. O carro novo

| | Argo OS (original) | **Cerato OS (este branch)** |
|---|---|---|
| Carro | Fiat Argo 2022 1.0 Firefly, manual, branco | **Kia Cerato 2012 SX3, preto** |
| Placa | RNH0F33 (Mercosul) | **PFD3G95** (Mercosul) |
| Câmbio | manual 5 marchas | **automático** |
| Central | Essgoo 9"/10", Android, **1 GB de RAM** (fraca) | **York K1000, Android 15, octa-core, 2 GB de RAM** |
| Região do mapa | Vale do Paranhana (Taquara, Parobé, Igrejinha, Três Coroas) | **Rio Grande do Sul inteiro**, base em Três Coroas |
| Pacote Android | `io.github.argoos` | `io.github.ceratoos` (instala ao lado, não substitui) |
| Onde fica o código | `argo-launcher`, branch `main` | `argo-launcher`, branch **`cerato`** |

## 2. O que é o sistema

Uma **launcher** (tela inicial) própria para a central multimídia, com visual escuro e detalhes em
vermelho, inspirado no painel da Tesla. Não tem ligação com a rede do carro (CAN/OBD): todos os dados
vêm do GPS da central, do celular por Bluetooth e do que o dono digita.

**Arquitetura**
- `web/index.html` (~75 KB, um arquivo só): toda a interface, em HTML/CSS/JS + three.js. Roda no
  navegador como **simulador** e é o mesmo código empacotado no APK. Tela de projeto 1280x720,
  escalada para caber em qualquer tela.
- `android/`: casca nativa em Kotlin com uma WebView carregando `web/`.
  - `MainActivity.kt`: WebView, botão Voltar (`window.ceratoBack()`), pedido de tela inicial.
  - `Bridge.kt`: ponte `window.CeratoNative.*` (GPS, abrir apps, tela dividida, mídia, volume).
  - `PhoneListenerService.kt`: NotificationListener que lê a sessão de mídia (Spotify) e notificações.
  - `Updater.kt`: lê `dist/version.json` no GitHub, baixa o APK e chama o instalador.
  - `Bus.kt`: eventos nativo → página (`window.ceratoNativeEvent(tipo, dados)`).
- `tools/build-apk.sh`: gera o APK assinado (precisa de JDK 17+ e Android SDK).
- `tools/mkregion.py`: monta `web/region.json` a partir do Overpass (OpenStreetMap).
- `tools/convert_dae.py` e `tools/lowpoly.mjs`: pipeline do carro 3D (export do SketchUp → GLB
  com Draco → versões leve e low poly). Os nomes de material (`Carro_Pintura`, `Carro_Vidros`, …)
  vêm do modelo do Argo.

**Telas**
1. **Início**: carro 3D girando (showroom), tanque e autonomia estimados, km do dia, média,
   lembretes (óleo, rodízio, licenciamento), música, clima, apps.
2. **Dirigir**: estrada 3D estilo Tesla seguindo a rota real, carro visto de trás, velocidade, placa
   de limite, marcha sugerida, card de curva (compacto, cresce perto da manobra), previsão de
   chegada, música e mapa em PiP (arrastável, ampliável).
3. **Ajustes**: cor do carro, cor de destaque, Desempenho (Básico / Leve / Alta qualidade), Celular
   (permissão de música e notificações), Atualizações pelo GitHub, simulação de viagem.

**Mapa e navegação**: mapa próprio offline (OpenStreetMap, rota por Dijkstra na central, sem
internet nem chave de API); opção online com MapLibre + OpenFreeMap; Waze/Google Maps abertos em
tela dividida (o Android não deixa uma launcher embutir outro app).

**Celular**: Spotify no celular → Bluetooth (AVRCP) → a central publica uma sessão de mídia que a
launcher lê. Notificações que chegam na central aparecem na tela e abaixam o volume por 4 s.
Detalhes e alternativas em [celular.md](celular.md).

## 3. Histórico da Argo OS (12 commits, 5/12/2026)

1. Simulador com mapa OpenStreetMap do Vale do Paranhana.
2. Simulador em tela inteira; controles de simulação nos Ajustes.
3. Modo Dirigir segue a rota real em 3D.
4. Início só com o carro 3D real; mapa e navegação ficam na tela Dirigir.
5. Placa Mercosul RNH0F33 no Argo 3D (dianteira e traseira).
6. Card de curva compacto; notificações do celular com volume abaixado.
7. **v0.3.0**: APK Android com GPS real, música, notificações e atualização pelo GitHub.
8. APK em `dist/` com link fixo; atualizador lê `dist/version.json`.
9. **v0.3.1**: só como tela inicial (HOME), sem ícone.
10. **v0.3.2**: modo de teste como aplicativo (ícone na gaveta, Voltar sai do app).
11. **v0.3.3**: modo leve. O dono disse: *"a passagem de tela de uma para outra é muito pesada,
    tudo travado"*.
12. **v0.3.4**: modo básico low poly. O dono pediu: *"uma visualização bem básica, low poly, que
    não gaste muito processamento. A minha central multimídia tem só 1 GB."*

Simulador publicado (artifact): https://claude.ai/artifact/BmmfNxB83FsnNiR5NaQmgS

## 4. Lições de desempenho (valem para o Cerato também)

Medidas num ambiente deliberadamente fraco (CPU 4x mais lenta, gráfico por software):

| | v0.3.2 | v0.3.3 (Leve) | v0.3.4 (Básico) |
|---|---|---|---|
| Início | 4 fps | 28 fps | 58 fps |
| Dirigir | 5 fps | 19 fps | 50 fps |
| Troca de tela | 1,4 s | 0,1 s | 0,05 s |

O que travava e como foi resolvido:
- `backdrop-filter: blur` nos cards: o Android refazia o desfoque a cada quadro do 3D. Agora usa
  fundo sólido.
- Trocar de tela ligava e desligava a neblina (fog), o que obriga o three.js a recompilar todos os
  shaders. Agora a neblina fica sempre ligada e só a distância muda; os shaders são pré-compilados.
- Carro pesado: 415 mil triângulos → 190 mil (Leve) → **17 mil (Básico)**.
- 3D na resolução real da tela (não 2x); Início a 20 qps, Dirigir a 30 qps; o 3D para quando um
  painel está aberto ou o app está em segundo plano.
- Decodificador Draco em WebAssembly.
- Básico: sem reflexos, sem brilho, sem antialias; os modelos grandes nem são carregados.

A York K1000 é octa-core com Android 15, provavelmente mais forte que a Essgoo de 1 GB. O padrão no
APK ainda é **Básico**; depois de testar no carro dá para subir o padrão para Leve ou Alta.

## 5. O que já foi adaptado neste branch

- Nome do app **Cerato OS**, pacote `io.github.ceratoos`, ponte JS `CeratoNative`, armazenamento
  `ceratoos.*` (não mistura com a Argo OS).
- Texto da tela: "Cerato 2012 · SX3"; cor padrão do carro **Preto**; "Cor do Cerato" nos Ajustes.
- Atualizador lê o branch `cerato` (`UPDATE_BRANCH`), para nunca instalar o APK do Argo por cima.
- Versão reiniciada em 0.1.0 (versionCode 1). `dist/` sem APK até o primeiro build.
- Documentação: Essgoo → York K1000.

## 5b. Feito na segunda rodada (6/12/2026)

- **Placa PFD3G95** no carro 3D.
- **Câmbio automático**: o quadro "Marcha sugerida" virou **Rumo** (bússola pelo GPS: N, NE, L, SE, S,
  SO, O, NO e graus). Sem ligação com o carro não dá para saber P/R/N/D.
- **Mapa do RS inteiro, offline** (OpenStreetMap, extrato de openstreetmap.fr):
  - `tools/mkstate.py` gera o pacote: tiles de desenho em 3 níveis (estado / 64 km / 8 km),
    `graph.bin` com 577 mil cruzamentos e 783 mil trechos de rua, 11 mil lugares e 94 mil ruas
    para a busca. Zip: ~56 MB (`dist/mapa-rs.zip`); descompactado: ~125 MB.
  - Rota: A* num Web Worker (não trava a tela). Medido no computador: Três Coroas → Porto Alegre
    92,6 km / 78 min; → Uruguaiana 715 km; cada uma em ~0,6 s.
  - Tempo de viagem pela velocidade da via (placa `maxspeed` do OSM ou padrão por tipo de via).
  - O mapa da tela carrega só os tiles visíveis (no máximo ~80 na memória); a estrada 3D é montada
    com as ruas num raio de ~1 km do carro e refeita a cada 600 m.
  - Busca de destino com teclado: cidades, vilas, bairros, localidades e ruas ("Rua Tal, Cidade"),
    mais os destinos recentes.
  - O APK traz embutido só um mapa pequeno do Vale do Paranhana (`web/mapa-base/`, 2 MB). O pacote
    do RS é instalado uma vez em Ajustes → Mapa do RS (importar o zip ou baixar), fica em
    `files/mapa/` e a página lê em `/mapa/` (`MapPack.kt`, `WebViewAssetLoader`).
  - Simulador: crie `web/mapa/` com o pacote descompactado (fica fora do git).
- APK v0.1.0 (pacote `io.github.ceratoos`), assinado com chave nova (`android/keystore/`, fora do git).
- Modo de desempenho padrão: **Básico** (bom para 2 GB). Dá para testar Leve em Ajustes → Desempenho.

## 5c. Terceira rodada (v0.2.0)

- **Carro 3D do Cerato 2012 SX3** feito em código (`tools/mkcerato.py` → `web/cerato-model.json`,
  ~5 mil triângulos, 100 KB), com as medidas oficiais do sedã (4530 x 1775 x 1460 mm, entre-eixos
  2650 mm, rodas 17"): faróis puxados para trás, grade estreita com moldura cromada, friso cromado
  nas janelas, coluna C larga, lanternas largas, rodas de liga de 5 raios, placa PFD3G95. O mesmo
  modelo é usado nos 3 modos de desempenho. Os modelos do Argo saíram (APK de 13,7 → 4,9 MB).
- **Radares fixos**: `tools/mkradares.py` → `web/radares.json` (589 radares do RS no OpenStreetMap,
  parte importada do Inmetro; vai dentro do APK). A base da ANTT (rodovias federais concedidas,
  CC-BY) não respondeu ao servidor daqui; dá para somar depois.
  - Radares sobre a rota (até 30 m dela, no sentido certo quando o radar tem direção) entram na rota.
  - A 200 m: aviso abre no alto com o limite (placa), a distância e o tempo até o radar, mais um
    bipe (desligável em Ajustes → Radares). Fica vermelho e bipa de novo se estiver acima do limite.
    Fecha sozinho depois de passar.
  - Fora da rota (GPS real), procura radar num cone de 25° à frente, em até 200 m.
- **Barra de progresso da viagem** no cartão do destino (tela Dirigir): km feitos, %, km que faltam,
  pontos amarelos nos radares (ficam cinza depois de passar) e o próximo radar. Barra fina também
  no cartão da rota no Início. Os radares também aparecem no mapa (PiP).
- Corrigido: a barra de status do topo ficava espremida (conflito de nome de estilo `.bar`).

## 5d. Quarta rodada (v0.3.0)

- **Km pelo GPS** (nada de OBD): o evento nativo `loc` soma distância só com precisão < 35 m, salto entre 4 e 400 m e velocidade > 1,2 m/s (ignora GPS "andando" com o carro parado). O modo simulação não soma no hodômetro.
- **Hodômetro** salvo em `store 'carm'` (`odo, oilAt, oilEv, oilDt, oilNt, tirAt, tirEv, lic`), gravado a cada 10 s e ao sair da tela.
- **Km do dia** em `store 'dia' {d:'AAAA-MM-DD', km}` vira à meia-noite; os últimos 7 dias ficam em `store 'hist'`. O card "Hoje" da Home mostra esse valor.
- **Tela Manutenção e km** (`#carSheet`): abre tocando nos lembretes da Home ou pelo card em Ajustes. Campos: km atual (acerta o hodômetro com o painel), km da última troca de óleo, intervalo (padrão 5.000), data, observação; rodízio (padrão 10.000) e mês do licenciamento. Os botões "Troquei agora" e "Fiz rodízio agora" gravam o km atual. Os lembretes ficam vermelhos quando faltam < 300 km ou quando estão atrasados.
- **Capas do Spotify**: o `PhoneListenerService` tenta ALBUM_ART, ART e DISPLAY_ICON da sessão de mídia; se nenhum vier, `Covers.kt` busca a capa no iTunes Search (600×600) e, como reserva, no Deezer. Fica em cache de 40 capas na memória. Precisa de internet, ou seja, do hotspot do celular.

## 5e. v0.3.1: Spotify pela notificação de mídia

- O `PhoneListenerService` (precisa de Acesso a notificações) pega a sessão de mídia de duas formas: pela lista de sessões ativas e pelo token `Notification.EXTRA_MEDIA_SESSION` da notificação MediaStyle do Spotify. Funciona com o Spotify instalado na central, sem Bluetooth.
- A escolha da sessão dá prioridade a quem está tocando e depois ao Spotify (`com.spotify.music`).
- Ordem da capa: bitmap da sessão, depois `ALBUM_ART_URI`/`ART_URI` (content:// ou https, via `Covers.fromUri`), depois o ícone grande da notificação (quando bate título e artista) e, por último, iTunes/Deezer.
- Controles: play/pausa/próxima/anterior pelo `transportControls`. Tocar na barra de progresso avança a música (`CeratoNative.mediaSeek(seg)`, só quando o app aceita ACTION_SEEK_TO). O cartão mostra o nome do app que está tocando. O botão Música abre o Spotify da central.

## 6. O que ainda falta

1. Carro 3D mais detalhado (opcional): "Kia Forte 2008" no Sketchfab (CC BY, uid
   `e8222efaf11c48caa4cf59857b46a97a`) exige conta para baixar.
2. **Consumo, tanque e autonomia**: valores do Argo 1.0 → tanque e médias do Cerato.
3. **Lembretes**: óleo/rodízio/licenciamento do Argo → do Cerato.
4. **Tela da York K1000**: confirmar resolução (1280x720? 1024x600? 2000x1200?) e testar o layout.
5. Testar na York K1000: mapa do RS, rotas longas, sessão de mídia do Bluetooth, volume pelo botão
   físico, tela dividida.
6. Ícone do app (hoje igual ao da Argo).
7. Mover para um repositório só do Cerato (pedido do dono; precisa ser criado no GitHub).
