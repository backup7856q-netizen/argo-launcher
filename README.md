# Argo OS

**Baixar o APK:** https://github.com/backup7856q-netizen/argo-launcher/raw/main/dist/argo-os.apk · [como instalar](docs/instalar.md)


Launcher própria para a central Essgoo (9"/10", Android) do Fiat Argo 2022 1.0 manual, branco.
Visual escuro com detalhes em vermelho, inspirado no painel da Tesla.

- `web/index.html`: a interface completa (simulador). É o mesmo código que vai dentro do APK.
- `web/region.json`: mapa OpenStreetMap: ruas de bairro das 11 cidades do Paranhana e arredores; vias principais de Porto Alegre e região metropolitana até Caxias do Sul e o litoral (39 cidades); no corredor Taquara–NH–POA também as vias de ligação dos bairros. Ruas de outras áreas são baixadas sob demanda com internet. Dados © colaboradores do OpenStreetMap (ODbL).
- `tools/mkregion.py`: gera o `region.json` a partir de exportações do Overpass (junta, simplifica e mantém os cruzamentos para a rota funcionar).

## Telas

1. **Início**: Argo em 3D girando, tanque e autonomia estimados, km do dia, média, lembretes (óleo, rodízio, licenciamento), rota resumida, música, clima e apps.
2. **Dirigir**: estrada 3D estilo Tesla com o Argo por trás, velocidade, placa de limite, marcha sugerida (câmbio manual), próxima manobra, previsão de chegada, música e mapa em PiP (arrastável, ampliável).

## De onde vêm os dados (sem ligação com o carro)

| Dado | Fonte |
|---|---|
| Velocidade, rumo, altitude, km rodados | GPS da própria central (`LocationManager`) |
| Marcha sugerida | calculada pela velocidade do GPS |
| Tanque e autonomia | estimados: registra-se o abastecimento e desconta-se pela média de consumo |
| Óleo, rodízio, licenciamento | lembretes por km/data, preenchidos pelo dono |
| Música | Spotify no celular, pelo Bluetooth (controles AVRCP / sessão de mídia) |
| Internet | hotspot do celular |

## Mapa e navegação

- **Mapa próprio (padrão)**: OpenStreetMap, offline, rota calculada na central (Dijkstra sobre as ruas). Não depende de internet nem de chave de API.
- **Mapa online, quando quiser mais detalhe**: MapLibre GL com tiles gratuitos (OpenFreeMap), sem chave.
- **Waze / Google Maps**: abertos em tela dividida ao lado da launcher, para trânsito e radares ao vivo. Android não deixa uma launcher "embutir" outro app dentro dela.

## Como vira APK

Casca Android nativa (Kotlin) com uma WebView carregando `web/`:

- intent `HOME` + `DEFAULT` no manifesto para virar launcher;
- ponte JS → nativo para GPS, abrir apps, tela dividida, mídia (NotificationListener / MediaSession) e volume;
- atualização pelo GitHub: o app consulta `releases/latest`, baixa o APK e chama o instalador do Android;
- GitHub Actions compila o APK e publica cada versão como release.

## Celular (Spotify, notificações, volume)

Veja [docs/celular.md](docs/celular.md).
