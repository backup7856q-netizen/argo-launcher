# Instalar a Cerato OS na central York K1000

## 1. Baixar o APK

Na central (navegador) ou no celular, abra:

**https://github.com/backup7856q-netizen/argo-launcher/raw/cerato/dist/cerato-os.apk**

Enquanto o repositório for privado, o navegador precisa estar logado na sua conta do GitHub para
baixar. Outro caminho é baixar no celular ou no computador e passar para a central por pendrive.

## 2. Instalar

1. Abra o arquivo `cerato-os.apk` baixado.
2. Se aparecer "Instalar apps desconhecidos", permita para o navegador ou o gerenciador de arquivos.
3. Toque em **Instalar**.

## 3. Primeira abertura (modo de teste: aplicativo)

Por enquanto a Cerato OS abre como **aplicativo normal**: tem ícone na gaveta, aparece nos recentes
e o botão **Voltar** fecha os painéis, volta para o Início e, no Início, sai do app (ele fica
aberto em segundo plano para voltar rápido).

1. Abra **Cerato OS** pela gaveta de aplicativos.
2. Permita a **localização**: é o GPS da central que dá velocidade e posição.
3. Em **Ajustes** (último ícone do dock) → **Celular** → **Permitir música e notificações**, ative
   a Cerato OS na lista.

### Depois dos testes: virar tela inicial

Em `android/app/src/main/AndroidManifest.xml`, troque o filtro da activity por
`MAIN` + `HOME` + `DEFAULT` (sem `LAUNCHER`) e gere de novo. Aí, no botão Início, escolha
**Cerato OS → Sempre**. Para voltar à tela antiga: Ajustes do Android → Apps padrão → App de início.

## 4. Mapa do Rio Grande do Sul (uma vez só)

O APK já vem com um mapa pequeno do Vale do Paranhana. Para navegar no **estado inteiro**, instale o
pacote do mapa (cerca de 56 MB, OpenStreetMap):

1. Passe o arquivo **`mapa-rs.zip`** para a central: Bluetooth do celular, pendrive ou download.
   O arquivo está em `dist/mapa-rs.zip` no repositório.
2. Na Cerato OS: **Ajustes → Mapa do RS → Importar arquivo mapa-rs.zip** e escolha o arquivo.
3. Espere chegar a 100% (descompacta cerca de 125 MB na memória da central). A tela recarrega sozinha.

Com o repositório público, também dá para tocar em **Baixar pela internet** (pelo hotspot do celular).
O mapa não precisa ser reinstalado a cada versão do app, só quando houver mapa novo.

## O que funciona no APK

- **GPS real:** velocidade, satélites, altitude, posição no mapa offline e recálculo de rota quando
  sai do caminho.
- **Navegação offline no RS inteiro** (com o mapa instalado): busca por cidade, bairro ou rua
  ("Rua Tal, Gramado"), rota calculada na central em menos de 1 s, recálculo ao sair do caminho.
- **Música:** nome, artista, tempo, capa (se a central repassar) e os botões tocar/pausar/próxima.
- **Notificações** que chegam na central: aviso na tela e volume abaixado por 4 s.
- **Volume** sincronizado com o botão físico da central.
- **Aplicativos:** a gaveta lista os apps instalados; Waze, Maps e Spotify abrem direto.
- **Atualização:** Ajustes → Atualizações pelo GitHub → Verificar agora.

"Simular viagem" em Ajustes continua lá para testar parado. No APK ela começa desligada.

## Atualização automática pelo GitHub

O botão "Verificar agora" lê `dist/version.json` no repositório; se a versão for mais nova, baixa
`dist/cerato-os.apk` e abre o instalador. Isso só funciona com o repositório **público**, porque a central não tem login do
GitHub. Com o repositório privado, atualize baixando o APK novo pelo link acima.

## Gerar um APK novo (para quem mexe no código)

```bash
tools/build-apk.sh          # gera android/app/build/outputs/apk/release/app-release.apk
```

Antes, aumente `versionCode` e `versionName` em `android/app/build.gradle.kts`. Depois copie o APK
para `dist/cerato-os.apk` e atualize a versão em `dist/version.json`.

A chave de assinatura (`cerato-release.jks` + `keystore.properties`) **não fica no git**. Coloque os
dois arquivos em `android/keystore/` antes de gerar. Sem a mesma chave, o Android não aceita
instalar a versão nova por cima da antiga. Guarde uma cópia em lugar seguro.
