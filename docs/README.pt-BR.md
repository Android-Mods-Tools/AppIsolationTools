# App Isolation Tools

[![GitHub stars](https://img.shields.io/github/stars/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=e0a500&label=stars)](https://github.com/Android-Mods-Tools/AppIsolationTools/stargazers)
[![GitHub release downloads](https://img.shields.io/github/downloads/Android-Mods-Tools/AppIsolationTools/total?style=flat-square&color=007ec6)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases)
[![GitHub release](https://img.shields.io/github/v/release/Android-Mods-Tools/AppIsolationTools?style=flat-square&color=2da44e)](https://github.com/Android-Mods-Tools/AppIsolationTools/releases/latest)
![Android 15–17](https://img.shields.io/badge/Android-15%E2%80%9317-168454?style=flat-square&logo=android&logoColor=white)

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · Português (Brasil) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

O App Isolation Tools é um gerenciador para Android **exclusivo para root temporário com bootloader bloqueado**. Ele permite configurar o isolamento por app, verificar se o mecanismo está em execução e inspecionar as montagens dos processos do app alvo.

## Como obter o app

Baixe o APK de lançamento em [GitHub Releases](https://github.com/Android-Mods-Tools/AppIsolationTools/releases) ou selecione **App Isolation Tools** no [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager).

O APK de lançamento inclui dois componentes compilados a partir do [commit `6f0d4e9` do mecanismo](https://github.com/Android-Mods-Tools/app-isolation-engine/commit/6f0d4e94adccab19d9f06a28528bc2d31b8c02cd). Você pode implantar e atualizar ambos pelo gerenciador sem precisar compilá-los manualmente:

- O mecanismo OnyxZygisk v1.09 modificado (`v1.09-isolation.1`)
- O módulo complementar `app_isolation_zn` para Zygisk Next (v1.1.0, exibido como `1.1.0-6f0d4e9`)

## Requisitos e limitações

- Android 15 / 16 / 17 (API 35 ou superior), ARM64. Isso inclui o arrows M08 com Android 16.
- Requer Zygisk Next ou OnyxZygisk v1.09. O OnyxZygisk tem prioridade quando ambos estão ativados.
- O gerenciador atua sobre apps pertencentes ao usuário principal do dispositivo (usuário 0).

**Dispositivos com bootloader desbloqueado (BLU) não são suportados.** Com a [Android Key Attestation](https://source.android.com/docs/security/features/keystore/attestation) baseada em hardware, um verificador consegue identificar o bootloader desbloqueado pelos campos `deviceLocked` e `verifiedBootState` em `RootOfTrust`. O isolamento de montagens e módulos não altera essa atestação.

Mesmo com o bootloader bloqueado, não há garantia de que o isolamento remova todos os vestígios de root ou que as verificações de um app específico sejam aprovadas.

## Como funciona o isolamento

- **Isolamento de montagens.** Em ambos os backends, o `StrictClean` cobre as montagens OverlayFS do Hybrid Mount em `/system/lib64` e `/vendor/lib64`, bem como montagens identificadas como relacionadas a root em `/adb/*`. Ele percorre as relações de `parent_id` para desmontar filhos antes dos pais, executa até três passagens e faz uma nova varredura para verificar se restou algum alvo.
- **Carregamento de módulos.** O mecanismo OnyxZygisk modificado ignora módulos Classic e FN tanto nos processos comuns quanto nos processos isolados dos apps selecionados. No Zygisk Next, o complemento isola as montagens.
- **Proteção opcional de caminhos.** Em sistemas TempRoot compatíveis, é possível usar o SUSFS baseado em LKM para ocultar os caminhos da própria ferramenta.

O APK alvo e suas verificações permanecem intactos. A ferramenta não faz hook em funções Java, JNI ou nativas do app alvo nem substitui resultados de verificação. O gerenciador não possui permissão `INTERNET` nem serviço persistente em segundo plano.

## Comparação entre backends

| Backend | Como funciona | Escopo e ressalvas |
| --- | --- | --- |
| OnyxZygisk v1.09 modificado | O mecanismo controla o carregamento de módulos e o `StrictClean`. | Abrange processos comuns e isolados dos apps selecionados. Os demais apps mantêm suas configurações. |
| Zygisk Next não modificado com complemento | `app_isolation_zn` aplica `StrictClean` conforme `policy.v1`. | Abrange os apps selecionados. Outros módulos Zygisk ainda podem ser carregados de acordo com suas próprias configurações. |
| Zygisk Next não modificado com integração KernelSU | A imposição da DenyList e o isolamento de montagens do KernelSU têm escopos diferentes. | O isolamento de montagens do KernelSU afeta todos os apps sem root com **Desmontar módulos** ativado no KernelSU. Até apps não selecionados podem perder acesso a drivers de GPU ou módulos de áudio. |

**A integração de montagens do KernelSU é somente leitura no gerenciador.** O gerenciador não registra nem remove montagens. A aba **Diagnóstico** exibe as configurações de `memory_type`, `linker` e DenyList do Zygisk Next, além das contagens de sincronização do KernelSU na inicialização atual. Essas contagens registram apenas inscrições de montagem e não permitem determinar se um app específico foi isolado nem quais módulos foram carregados.

Não há benchmarks comparativos de tempo de inicialização ou uso de memória com o mesmo dispositivo, app e conjunto de módulos. A tabela descreve diferenças de escopo e não faz afirmações sobre desempenho relativo ou taxas garantidas de bloqueio.

## Configuração inicial

Abra o gerenciador, conceda acesso root e verifique o backend detectado e a versão em **Diagnóstico**.

Quando o gerenciador não consegue confirmar o acesso root, ele exibe **Acesso root indisponível** no lugar de erros brutos do `su`. Conceda permissão de superusuário ao App Isolation Tools no seu gerenciador de root, como o KernelSU, e toque em **Verificar novamente**.

### Zygisk Next

Instale o Zygisk Next separadamente. Na aba **Apps**, selecione **Instalar módulo integrado** em **Mecanismo do sistema**. Após a instalação, salve seu trabalho, toque em **Reiniciar agora** no topo da tela e confirme a reinicialização do dispositivo.

A imposição da DenyList impede o carregamento do complemento nos apps listados. Se o aviso de conflito aparecer, você pode selecionar **Mudar para apenas desmontar (just_umount)** no cartão de aviso. **Essa alteração afeta toda a DenyList.**

### OnyxZygisk v1.09

Selecione **Preparar atualização do mecanismo** para fazer backup dos arquivos atuais e preparar o mecanismo compatível. Salve seu trabalho, selecione **Ativar mecanismo · Reinicialização suave** e confirme. Isso recarrega o daemon e o framework do Android juntos, fechando os apps em execução.

O gerenciador também reconhece um mecanismo instalado diretamente como preparado quando os hashes SHA-256 dos arquivos do módulo e do ambiente de execução correspondem às cópias integradas. Instalar o mecanismo diretamente não cria backup de restauração no gerenciador.

## Escolher um app alvo

1. Toque em **Escolher app alvo** para abrir o seletor em tela cheia. Pesquise pelo nome do app ou do pacote e filtre por **Apps do usuário**, **Isolados** ou **Todos**. **Todos** lista os apps elegíveis que o Android permite ao gerenciador visualizar.
2. Toque em um app para voltar ao gerenciador. Apenas selecionar um app não altera suas configurações.
3. Ative ou desative **Isolar na próxima abertura** e confirme em **Aplicar a este app**. Apenas o app alvo é fechado; a alteração passa a valer na próxima vez que você abri-lo. Não é necessária reinicialização suave nem reinicialização do dispositivo.
4. Toque em uma linha em **Apps isolados** para alternar o app exibido sem alterar suas configurações.

**Isolado** indica que existe uma regra de isolamento salva. **Diagnóstico** mostra o status de carregamento do mecanismo, os processos alvo e a contagem de montagens OverlayFS do sistema. Abra o app alvo para verificar o comportamento real.

## SUSFS baseado em LKM no TempRoot

### Detecção automática

O cartão SUSFS aparece em **Apps** e **Diagnóstico** somente quando `susfs_guard_lkm` está em execução (`live`) e o KernelSU reporta tanto `Supported` para SUSFS quanto o recurso `SUSFS_LKM_MODULES`. O gerenciador aceita um `ksud` via link simbólico somente se ele resolver para um arquivo regular executável sob `/data/adb`.

O cartão exibe a versão, os principais recursos ativados e as contagens de caminhos registrados e totais entre os caminhos existentes da ferramenta. Ele mostra **Desconhecido** se a contagem não estiver disponível. A contagem por si só não identifica quem registrou um caminho nem o que cada app consegue enxergar.

O cartão em **Diagnóstico** é somente leitura. O patch oficial de código-fonte do kernel KernelSU não é suportado. Dispositivos sem SUSFS mantêm a interface habitual sem o cartão.

### Proteger os caminhos da própria ferramenta (opcional)

**Proteger caminhos da ferramenta** aparece na aba **Apps** quando `CONFIG_KSU_SUSFS_SUS_PATH` está ativado e o gerenciador consegue ler e gravar em `/proc/susfs_path`.

- **Ative** e confirme para registrar individualmente em `/proc/susfs_path` cada caminho existente e ainda não registrado da tabela abaixo (até quatro caminhos).
- **Desative** para remover apenas os caminhos adicionados pelo gerenciador durante a inicialização atual. Ele usa o ID de inicialização e seu registro de adições para preservar registros manuais pré-existentes e regras de outros módulos.
- **A ressincronização** ocorre automaticamente no máximo uma vez por sessão se o gerenciador detectar registros ausentes ao ser aberto — por exemplo, após reiniciar o dispositivo com a proteção ativada. Você também pode tocar em **Sincronizar agora** quando houver registros faltando.

### Recuperação automática de permissões de diretório

O gerenciador verifica as permissões antes de cada operação de caminho e restaura as permissões seguras originais depois, mesmo que a operação falhe. Ele também reexamina os diretórios ao final de cada operação de ativação, desativação ou sincronização. Se as permissões permitirem gravação para grupo ou outros usuários, como `0777`, ele restaura os padrões abaixo:

| Diretório | Padrão de recuperação |
| --- | --- |
| `/data/adb/app-isolation-tools` | `0700` |
| `/data/adb/onyxzygisk` | `0555` |
| `/data/adb/modules/onyxzygisk` | `0755` |
| `/data/adb/modules/app_isolation_zn` | `0755` |

## Atualizações e recuperação

O gerenciador verifica atualizações ao ser aberto ou quando você solicita uma verificação de status. Se a versão instalada diferir da versão integrada, ele prepara automaticamente as atualizações elegíveis. O OnyxZygisk exige uma implantação prévia feita pelo gerenciador; para o Zygisk Next, o complemento já precisa estar instalado e sem atualização pendente.

O gerenciador tenta uma atualização automática no máximo uma vez por backend por sessão. Uma Snackbar informa a conclusão, e o cartão no topo da aba **Apps** permanece visível com a ação necessária para aplicar a atualização. **As atualizações nunca disparam reinicialização automática.** Tanto a reinicialização suave quanto a reinicialização do dispositivo exigem sua confirmação explícita.

- **Para desativar o isolamento de um app**, desative o interruptor de isolamento dele e confirme. Para um app desinstalado, selecione-o na lista **Apps isolados** e escolha **Remover este registro**.
- **Restaurar política de isolamento** faz backup de um arquivo de política danificado e mantém regras válidas e sem ambiguidade. Se nenhuma puder ser recuperada, a política ficará vazia.
- **Zygisk Next** mantém suas configurações de isolamento quando você seleciona **Remover módulo**. Isso remove o complemento e quaisquer arquivos de atualização pendentes. Um complemento em execução para após reiniciar o dispositivo.
- **OnyxZygisk** oferece **Restaurar mecanismo anterior** para restaurar os arquivos salvos preservando todas as regras de isolamento de apps. Se uma atualização foi interrompida, execute esta etapa de recuperação primeiro. A versão restaurada entra em vigor quando o mecanismo do sistema é recarregado.

## Idiomas suportados

O app oferece suporte a 10 idiomas:

- English / 日本語 / 한국어 / 简体中文 / 繁體中文 / Русский / Português (Brasil) / Bahasa Indonesia / Türkçe / Español

Há suporte para a configuração de idioma por app do Android 13 ou superior (`locales_config.xml`), permitindo escolher o idioma de exibição individualmente nas Configurações do Android.

## Código-fonte e licença

O [gerenciador](https://github.com/Android-Mods-Tools/AppIsolationTools) e o [mecanismo](https://github.com/Android-Mods-Tools/app-isolation-engine) são publicados sob a licença [AGPL-3.0](../LICENSE). O autor é ryuya0124. Abra **Sobre** → **Licenças de código aberto** para consultar as licenças e avisos do OnyxZygisk upstream e das dependências.

[Documentação para desenvolvedores](DEVELOPMENT.md) · [Ambiente de compilação](build-environment.md) · [Instruções de lançamento](releasing.md)

## Apoie o desenvolvimento

Se este projeto é útil para você, considere apoiar meu trabalho pelo [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Apoie o desenvolvimento](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
