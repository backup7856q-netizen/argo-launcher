# Instalar a Argo OS na central Essgoo

## 1. Baixar o APK

Na central (navegador) ou no celular, abra:

**https://github.com/backup7856q-netizen/argo-launcher/raw/main/dist/argo-os.apk**

Enquanto o repositório for privado, o navegador precisa estar logado na sua conta do GitHub para
baixar. Outro caminho é baixar no celular ou no computador e passar para a central por pendrive.

## 2. Instalar

1. Abra o arquivo `argo-os.apk` baixado.
2. Se aparecer "Instalar apps desconhecidos", permita para o navegador ou o gerenciador de arquivos.
3. Toque em **Instalar**.

## 3. Primeira abertura (modo de teste: aplicativo)

Por enquanto a Argo OS abre como **aplicativo normal**: tem ícone na gaveta, aparece nos recentes
e o botão **Voltar** fecha os painéis, volta para o Início e, no Início, sai do app (ele fica
aberto em segundo plano para voltar rápido).

1. Abra **Argo OS** pela gaveta de aplicativos.
2. Permita a **localização**: é o GPS da central que dá velocidade e posição.
3. Em **Ajustes** (último ícone do dock) → **Celular** → **Permitir música e notificações**, ative
   a Argo OS na lista.

### Abrir sozinha ao ligar o carro

Em **Ajustes → Desempenho → Ao ligar o carro**:

1. Deixe ligado **"Abrir a Argo OS sozinha quando a central liga ou acorda"** (vem ligado).
2. Toque em **Permitir abrir sozinha** e ative a Argo OS em **Sobrepor a outros apps**. No Android 10 ou mais novo, sem essa permissão o sistema bloqueia a abertura automática.
3. (Opcional, mais firme) **Usar como tela inicial** → escolha **Argo OS**. Aí ela também abre no botão Início. Para desfazer: **Voltar à tela inicial de fábrica**.

Como funciona: a Argo OS abre uns 4 s depois de a central ligar (e de novo aos 9 s, caso o launcher de fábrica tenha aberto por cima). Muitas centrais não desligam de verdade: com a chave desligada elas só entram em espera. Por isso, quando a tela fica apagada por mais de 20 s e acende de novo, a Argo OS também volta para a frente. Esse retorno depende do acesso a notificações estar liberado.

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

O botão "Verificar agora" lê `dist/version.json` no repositório; se a versão for mais nova, baixa
`dist/argo-os.apk` e abre o instalador. Isso só funciona com o repositório **público**, porque a central não tem login do
GitHub. Com o repositório privado, atualize baixando o APK novo pelo link acima.

## Gerar um APK novo (para quem mexe no código)

```bash
tools/build-apk.sh          # gera android/app/build/outputs/apk/release/app-release.apk
```

Antes, aumente `versionCode` e `versionName` em `android/app/build.gradle.kts`. Depois copie o APK
para `dist/argo-os.apk` e atualize a versão em `dist/version.json`.

A chave de assinatura (`argo-release.jks` + `keystore.properties`) **não fica no git**. Coloque os
dois arquivos em `android/keystore/` antes de gerar. Sem a mesma chave, o Android não aceita
instalar a versão nova por cima da antiga. Guarde uma cópia em lugar seguro.

## Se a tela ficar preta ou travar

- Toque 5 vezes rápido no canto de cima à esquerda: abre o diagnóstico da central (versão do Android
  e do WebView, últimos erros) com os botões "Tentar de novo", "Modo seguro (sem 3D)", "Ajustes do
  Android", "Trocar tela inicial" e "Atualizar WebView".
- Se a página não abre, cai ou aparece toda preta, a Argo OS liga sozinha o **modo seguro** (tudo
  funciona, só o desenho 3D fica parado). Para voltar, toque no aviso vermelho no alto da tela ou em
  Ajustes → Sobre.

