# Cerato OS: contexto do projeto

Este documento junta tudo o que importa da conversa em que a **Argo OS** foi feita (sessão
"Launcher personalizado York K1000", 5/12/2026) e o que muda para o novo carro. Serve para
continuar o trabalho em qualquer sessão nova sem perder o histórico.

## 1. O carro novo

| | Argo OS (original) | **Cerato OS (este branch)** |
|---|---|---|
| Carro | Fiat Argo 2022 1.0 Firefly, manual, branco | **Kia Cerato 2012 SX3, preto** |
| Placa | RNH0F33 (Mercosul) | *a definir* |
| Central | Essgoo 9"/10", Android, **1 GB de RAM** (fraca) | **York K1000, Android 15, octa-core** |
| Região do mapa | Vale do Paranhana (Taquara, Parobé, Igrejinha, Três Coroas) | *a confirmar (por ora a mesma)* |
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

## 6. O que ainda é do Argo (falta fazer)

1. **Carro 3D**: `web/argo-model*.json` ainda é o Argo. Precisa de um modelo do Cerato 2012
   (2ª geração, sedã). Caminhos: o dono manda um arquivo (SketchUp/.dae/.glb/.obj), ou se busca um
   modelo de uso livre, ou se faz um low poly estilizado do sedã. Depois: renomear para
   `cerato-model*.json`, ajustar a escala, a posição das placas e os nomes de material.
2. **Placa**: `PLATE='RNH0F33'` em `web/index.html` → placa do Cerato.
3. **Câmbio e marcha sugerida**: `gearOf()` e o aviso "Hora de subir a marcha" foram feitos para o
   Argo manual de 5 marchas. Se o Cerato for automático, trocar por indicador de modo (P/R/N/D) ou
   tirar; se for manual, ajustar as faixas de velocidade para o motor dele.
4. **Consumo, tanque e autonomia**: valores do Argo 1.0 → tanque e médias do Cerato.
5. **Lembretes**: óleo/rodízio/licenciamento do Argo → do Cerato.
6. **Região do mapa**, se o Cerato rodar em outra cidade (`tools/mkregion.py`).
7. **Tela da York K1000**: confirmar resolução (1280x720? 1024x600? 2000x1200?) e testar o layout.
8. **Chave de assinatura nova** (`android/keystore/cerato-release.jks`, fora do git) e primeiro APK.
9. Testar na York K1000: sessão de mídia do Bluetooth, volume pelo botão físico, tela dividida.
10. Ícone do app (hoje igual ao da Argo).
