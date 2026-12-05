# Instalar a Argo OS na central Essgoo

## 1. Baixar o APK

Na central (navegador) ou no celular, abra:

**https://github.com/backup7856q-netizen/argo-launcher/releases/latest/download/argo-os.apk**

Enquanto o repositório for privado, o navegador precisa estar logado na sua conta do GitHub para
baixar. Outro caminho é baixar no celular ou no computador e passar para a central por pendrive.

## 2. Instalar

1. Abra o arquivo `argo-os.apk` baixado.
2. Se aparecer "Instalar apps desconhecidos", permita para o navegador ou o gerenciador de arquivos.
3. Toque em **Instalar**.

## 3. Primeira abertura

1. Abra **Argo OS** e permita a **localização**: é o GPS da central que dá velocidade e posição.
2. Em **Ajustes** (último ícone do dock) → **Celular** → **Permitir música e notificações**, ative
   a Argo OS na lista. É isso que mostra a música do Spotify que toca no celular pelo Bluetooth e
   os avisos das notificações.
3. Para ela virar a tela inicial: aperte o botão **Início** da central e escolha **Argo OS** →
   **Sempre**. Se não perguntar, vá em Ajustes do Android → Apps → Apps padrão → App de início.

Para voltar à tela antiga da Essgoo: Ajustes do Android → Apps padrão → App de início.

## O que funciona no APK

- **GPS real:** velocidade, satélites, altitude, posição no mapa offline e recálculo de rota quando
  sai do caminho.
- **Navegação offline** por Taquara, Parobé, Igrejinha, Três Coroas e as estradas entre elas.
- **Música:** nome, artista, tempo, capa (se a central repassar) e os botões tocar/pausar/próxima.
- **Notificações** que chegam na central: aviso na tela e volume abaixado por 4 s.
- **Volume** sincronizado com o botão físico da central.
- **Aplicativos:** a gaveta lista os apps instalados; Waze, Maps e Spotify abrem direto.
- **Atualização:** Ajustes → Atualizações pelo GitHub → Verificar agora.

"Simular viagem" em Ajustes continua lá para testar parado. No APK ela começa desligada.

## Atualização automática pelo GitHub

O botão "Verificar agora" consulta a última versão publicada em Releases, baixa o APK e abre o
instalador. Isso só funciona com o repositório **público**, porque a central não tem login do
GitHub. Com o repositório privado, atualize baixando o APK novo pelo link acima.

## Gerar um APK novo (para quem mexe no código)

```bash
tools/build-apk.sh          # gera android/app/build/outputs/apk/release/app-release.apk
```

Antes, aumente `versionCode` e `versionName` em `android/app/build.gradle.kts` e publique o APK
como `argo-os.apk` numa nova Release com a tag `vX.Y.Z`. A chave de assinatura fica em
`android/keystore/`. Sem ela não dá para atualizar por cima, então não apague.
