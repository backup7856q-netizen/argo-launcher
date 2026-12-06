# Conexão com o celular: Spotify, notificações e volume

Como a Argo OS (rodando na central Essgoo) vai mostrar a música do Spotify que toca no celular,
receber as notificações e abaixar o volume quando uma chega.

## Resumo

| O quê | Por onde | Precisa de |
|---|---|---|
| Áudio do Spotify | Bluetooth A2DP (já funciona hoje na central) | nada novo |
| Nome da música, artista, tempo, play/pausa/próxima | Bluetooth AVRCP → MediaSession do Android da central | permissão "Acesso a notificações" para a launcher |
| Capa do álbum | AVRCP 1.6 (se a central suportar) **ou** app companheiro **ou** API do Spotify pela internet do hotspot | depende da opção |
| Notificações (WhatsApp, SMS, ligações) | **app companheiro** no celular → Wi‑Fi do hotspot → launcher | instalar o app no celular |
| Abaixar e devolver o volume | launcher na central (AudioManager) | nada novo |

## 1. Música do Spotify

O celular já manda o áudio pela conexão Bluetooth A2DP. Junto com o áudio vai o perfil **AVRCP**,
que leva os dados da faixa (título, artista, álbum, duração, posição) e aceita comandos (tocar,
pausar, próxima, anterior).

Na central, o app de Bluetooth do sistema recebe isso e normalmente publica uma **MediaSession**
do Android. A launcher lê essa sessão assim:

1. A launcher declara um `NotificationListenerService` (só para ganhar o direito de ler sessões de mídia).
2. Na primeira abertura, o usuário libera "Acesso a notificações" para a Argo OS em Ajustes do Android.
3. A launcher chama `MediaSessionManager.getActiveSessions(componente)` e escuta
   `addOnActiveSessionsChangedListener`.
4. Para a sessão ativa, `MediaController.getMetadata()` traz título, artista e duração, e
   `getPlaybackState()` traz a posição e se está tocando.
5. Os botões da launcher chamam `controller.getTransportControls().play() / pause() / skipToNext()`.
   Se o app de Bluetooth não declara essas ações, a launcher manda a tecla de mídia direto para a sessão.

**Como a Argo OS escolhe e mostra a música (v0.8.0):**
- acompanha todas as sessões de mídia; a escolhida é a fonte fixada pelo usuário ou, senão, a que
  está tocando (com título), dando preferência ao Spotify e ao Bluetooth do celular;
- também pega a sessão pela notificação do player (`EXTRA_MEDIA_SESSION`), para centrais em que a
  lista de sessões vem vazia, e usa o título/texto dessa notificação se a sessão vier sem nome;
- mostra título, artista e álbum exatamente como a sessão manda; a posição avança na tela a partir do
  último aviso do player e é conferida de novo depois de cada comando;
- a aba **Música** (dock) tem capa grande, barra que dá para arrastar e ±15 s quando o app aceita
  (`ACTION_SEEK_TO`), fontes, botão Atualizar e o estado do acesso;
- a tela confere a cada 10 s se o acesso está liberado e o serviço ligado (pede ao Android para
  religar o serviço se ele caiu) e relê as sessões quando nada está tocando.

**Risco conhecido:** algumas centrais chinesas usam um app de Bluetooth próprio que não publica
MediaSession. Se a Essgoo for assim, as alternativas são, em ordem:
- ler os broadcasts que esse app manda (cada fabricante tem os seus; dá para descobrir com
  `adb logcat` tocando uma música);
- receber os dados da faixa pelo app companheiro (seção 2), que lê a MediaSession do Spotify
  direto no celular, com capa e tudo.

**Capa do álbum:** o AVRCP só manda a capa na versão 1.6 com "Cover Art", e poucas centrais
suportam. A Argo OS tenta, nesta ordem: a imagem da sessão de mídia; a URI de capa da sessão
(`content://` do Spotify instalado na central); a imagem grande da notificação do player; e, por
fim, uma busca pelo nome da música e do artista no iTunes Search e no Deezer pela internet do
hotspot (sem login nem chave). As 40 últimas capas ficam na memória.

## 2. Notificações do celular

O Bluetooth comum da central só repassa SMS (perfil MAP), e nem sempre. Ele **não** repassa
WhatsApp nem outros apps. Por isso o caminho é um **app companheiro** pequeno no celular:

- **Celular Android:** o app usa `NotificationListenerService` para ver cada notificação (e a
  MediaSession do Spotify) e manda um JSON para a central.
- **Transporte:** pelo Wi‑Fi do hotspot que o celular já cria para a central. O celular é o
  roteador, então a launcher acha o celular no gateway da rede e abre um WebSocket local. Não
  passa nada pela internet. Na primeira vez, um código de 4 dígitos na tela pareia os dois.
  Plano B: Bluetooth (RFCOMM/BLE), mais lento, mas funciona sem hotspot.
- **Filtro:** no app companheiro, o usuário escolhe quais apps avisam (por exemplo só WhatsApp e
  Telefone). Isso evita distração.
- **iPhone:** o iOS não deixa apps lerem notificações. Dá para usar o ANCS (o protocolo que os
  relógios usam via BLE), mas é bem mais trabalhoso. Prioridade: Android primeiro.

Formato da mensagem (exemplo):

```json
{"type":"notification","app":"WhatsApp","title":"Mãe","text":"Chegou bem?","time":1733420000}
{"type":"media","title":"Faixa","artist":"Artista","duration":204,"position":38,"playing":true,"art":"data:image/jpeg;base64,..."}
```

## 3. Abaixar o volume e devolver

Quando chega uma notificação, a launcher:

1. guarda o volume atual de `STREAM_MUSIC`;
2. baixa para cerca de 35% (`AudioManager.setStreamVolume`);
3. mostra o aviso na tela (e opcionalmente toca um som curto ou lê a mensagem em voz);
4. depois de cerca de 4 s sem nova notificação, volta ao volume guardado;
5. se o motorista mexer no volume nesse meio-tempo, a launcher respeita e não devolve.

O jeito "oficial" do Android seria pedir foco de áudio com `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`,
que faz o sistema abaixar a música sozinho. Mas em muitas centrais o áudio do Bluetooth não
responde a esse pedido. Por isso o plano usa o controle direto do volume, com o pedido de foco
como complemento. Precisa ser testado na Essgoo, porque algumas centrais controlam o volume pelo
microcontrolador (MCU) e não pelo Android.

Isso já está simulado no artefato: em Ajustes → Celular → "Testar notificação". Durante a viagem
simulada também chega uma notificação de exemplo a cada 80 s. O número do volume fica vermelho
enquanto está abaixado.

## 4. CarPlay pelo ZLink

O ZLink manda a tela do iPhone por Wi-Fi como vídeo, então a Argo OS não consegue ler o que aparece dentro dele. Sem precisar abrir nada, ela lê tudo o que o ZLink repassa ao Android da central:

- **Conexão:** quando o ZLink fica com a notificação fixa ou com uma sessão de mídia, aparece o selo "CarPlay" na barra de cima.
- **Música:** o Spotify e o Bluetooth sempre têm prioridade. O ZLink só entra quando não há nenhum outro player: a música vem da sessão de mídia do ZLink, se ele cria uma. Também vem dos avisos "metachanged" (broadcasts que players e apps de central mandam para o painel), se ele os manda. Sem nenhum dos dois, o card mostra "CarPlay conectado · Tocando no iPhone", e play, pausa, próxima e anterior vão como teclas de mídia, iguais aos botões do volante.
- **Rota:** notificações de navegação viram o painel com a seta no Dirigir e no Início quando a Argo OS não tem rota própria.
- **Diagnóstico:** em Ajustes → Som e celular → CarPlay pelo ZLink → "Ver o que o CarPlay envia" aparecem as sessões, as notificações e os broadcasts recebidos. Com o iPhone conectado, uma música tocando e uma rota ativa, uma foto dessa tela mostra exatamente o que o ZLink entrega.

Limite: o que o ZLink não repassar ao Android não tem como ser lido (o vídeo do CarPlay não traz texto).

## O que testar primeiro na central de verdade

1. Com o celular tocando Spotify pelo Bluetooth, instalar um APK de teste que só lista
   `getActiveSessions` e mostra o que aparece. Isso responde se a Essgoo publica MediaSession.
2. Testar se `setStreamVolume(STREAM_MUSIC)` muda o volume do Bluetooth na central.
3. Ver o IP do celular no hotspot (gateway) a partir da central.
