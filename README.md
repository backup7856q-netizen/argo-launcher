# Cerato OS

Launcher própria para a central **York K1000** (Android 15, octa-core) do **Kia Cerato 2012 SX3 preto**.
Copiada da [Argo OS](https://github.com/backup7856q-netizen/argo-launcher/tree/main) (branch `main`) e
adaptada para este carro. Visual escuro com detalhes em vermelho, inspirado no painel da Tesla.

> **Contexto completo do projeto (o que foi feito na Argo, decisões e o que falta para o Cerato):**
> [docs/CONTEXTO-CERATO.md](docs/CONTEXTO-CERATO.md)

**Baixar o APK (quando houver):** https://github.com/backup7856q-netizen/argo-launcher/raw/cerato/dist/cerato-os.apk · [como instalar](docs/instalar.md)

- `web/index.html`: a interface completa (simulador). É o mesmo código que vai dentro do APK.
- **Mapa do RS inteiro, offline**: `dist/mapa-rs.zip` (~56 MB), instalado uma vez em Ajustes → Mapa do RS. O APK traz só um mapa pequeno do Vale do Paranhana (`web/mapa-base/`). Dados © colaboradores do OpenStreetMap (ODbL).
- `web/cerato-model.json`: carro 3D low poly do Cerato 2012 SX3 (gerado por `tools/mkcerato.py`).
- `web/radares.json`: radares fixos do RS (OpenStreetMap), gerado por `tools/mkradares.py`.
- `tools/mkstate.py`: gera o pacote do mapa (tiles, grafo de rotas, busca) a partir do extrato .osm.pbf do RS.
- `android/`: casca Kotlin com WebView (pacote `io.github.ceratoos`).

## Telas

1. **Início**: carro 3D girando, tanque e autonomia estimados, km do dia, média, lembretes (óleo, rodízio, licenciamento), música, clima e apps.
2. **Dirigir**: estrada 3D estilo Tesla com o carro por trás, velocidade, placa de limite, rumo (bússola), próxima manobra, previsão de chegada, música e mapa em PiP.
3. **Para onde?**: busca por cidade, bairro ou rua em todo o RS; rota calculada na central, sem internet.

## De onde vêm os dados (sem ligação com o carro)

| Dado | Fonte |
|---|---|
| Velocidade, rumo, altitude, km rodados | GPS da própria central (`LocationManager`) |
| Rumo (bússola) | GPS da central (câmbio automático: sem marcha sugerida) |
| Tanque e autonomia | estimados: registra-se o abastecimento e desconta-se pela média de consumo |
| Óleo, rodízio, licenciamento | lembretes por km/data, preenchidos pelo dono |
| Música | Spotify no celular, pelo Bluetooth (AVRCP / sessão de mídia) |
| Internet | hotspot do celular |

## Celular (Spotify, notificações, volume)

Veja [docs/celular.md](docs/celular.md).
