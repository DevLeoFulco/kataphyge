# Kataphyge

**Kataphyge** (do grego *kataphygē*, "refúgio, abrigo seguro") é um **produto/ecossistema** de inteligência situacional, análise de riscos urbanos e resposta preventiva em tempo real. Não é um aplicativo único monolítico: é formado por **3 aplicações desktop independentes e autônomas**, apoiadas por 2 módulos compartilhados.

> **Status:** estrutura Maven multi-módulo em evolução, com POC cartográfico validado no Windows com JavaFX 21 e decisões arquiteturais documentadas nos ADR 0001 a 0003. Funcionalidades de produto continuam planejadas; ainda não há aplicação desktop completa nem build de distribuição.

## Arquitetura

```text
   Fontes públicas, abertas e anonimizadas
                  │  somente GET (allowlist + sanitização LGPD)
          ┌───────┴────────┐
          ▼                ▼
    ┌──────────┐     ┌──────────┐
    │ Tsaphah  │◄───►│  Binah   │
    └────┬─────┘     └────┬─────┘
         │  malha P2P/local│
         │ HTTP/WebSocket  │
         └──►┌─────────┐◄──┘
             │  Gadar  │──────►  Plataformas externas
             └─────────┘         (único com egress ativo)
```

## Módulos

| Módulo | Tipo | Função | Acesso externo |
|---|---|---|---|
| `kataphyge-tsaphah-app` | Desktop (*O Atalaia*) | Captura, cruzamento e visualização em mapa, em tempo real, de fluxos quantitativos e anonimizados de movimentação urbana | Somente leitura (`GET`), via `kataphyge-core` |
| `kataphyge-binah-app` | Desktop (*O Discernimento*) | Filtragem, classificação e renderização de camadas de riscos, incidentes e danos em tempo real | Somente leitura (`GET`), via `kataphyge-core` |
| `kataphyge-gadar-app` | Desktop (*A Muralha*) | Simulação preditiva, auditoria criptográfica imutável e ação preventiva | **Único** autorizado a egress/integração ativa (órgãos de segurança, Defesa Civil, alertas, atuadores) |
| `kataphyge-core` | Compartilhado | Contratos e infraestrutura comuns, incluindo o wrapper controlado de ingestão pública | Não é uma aplicação |
| `kataphyge-ui-common` | Compartilhado | Componentes de interface e recursos de mapa comuns aos três desktops | Não é uma aplicação |

## Autonomia e integração

- Cada desktop pode ser aberto individualmente, no mesmo computador ou em dispositivos distintos, operado por especialistas diferentes.
- Cada desktop possui seu **próprio banco local embutido** (H2 `GEOMETRY` + `SPATIAL INDEX`, com JTS) e funciona normalmente com os outros dois fechados.
- Quando abertos simultaneamente, comunicam-se em **malha P2P/local via HTTPS/WSS com mTLS obrigatório**, inclusive em `localhost`, sem modo sem autenticação (tráfego interno Kataphyge; ver ADR 0002), compartilhando eventos e snapshots para dar a cada especialista visão situacional do todo, sem acoplamento.

## Stack planejada

| Camada | Tecnologia |
|---|---|
| Linguagem e runtime | Java 21 LTS (Virtual Threads) |
| Modularidade | JPMS (`module-info.java`) |
| Build | Maven multi-módulo |
| Interface | JavaFX (MVVM) + AtlantaFX / ControlsFX |
| Mapa e geometria | OpenLayers 10.11.0 (WebView, Canvas 2D) + JTS |
| Persistência local | H2 `GEOMETRY` + `SPATIAL INDEX` e JTS 1.20.0 |
| Criptografia e auditoria | Bouncy Castle |

## POC cartográfico offline

A persistência espacial do MVP usa o suporte nativo do H2 2.3.232 (`GEOMETRY` e índice espacial R-Tree via `SPATIAL INDEX`) com JTS 1.20.0; H2GIS não é usado.

O JavaFX 21 WebView foi validado no Windows e não disponibiliza WebGL. O motor cartográfico do MVP passa a ser **OpenLayers 10.11.0 em Canvas 2D**, sem tráfego de tiles externos. O POC oferece camadas vetoriais locais para São Paulo e Recife e permite carregar tiles XYZ (`{z}/{x}/{y}.png` ou `.webp`) de um diretório ou arquivo ZIP local. O servidor de tiles escuta somente em `127.0.0.1` e valida cada caminho; a CSP não libera origens externas.

Para abrir o POC isoladamente a partir da raiz do repositório, instale primeiro o módulo compartilhado `kataphyge-core` no repositório Maven local e então execute a UI:

```powershell
mvn -pl kataphyge-core install
mvn -pl kataphyge-ui-common javafx:run
```

O comando `-pl kataphyge-ui-common` sozinho não compila dependências irmãs do reactor; sem a instalação prévia, Maven pode resolver uma versão antiga de `kataphyge-core` do repositório local, que não contém a API atual.

## Conformidade LGPD

- **Dados pessoais identificáveis (PII) são proibidos no MVP**, assim como biometria e rastreamento individual.
- São admitidos **apenas dados públicos, abertos e anonimizados**.
- Sanitização LGPD é obrigatória na entrada de todo dado externo.
- Fonte cuja natureza pública ou anonimização seja juridicamente ambígua exige validação humana antes da ingestão.

## Segurança (Zero Trust)

- Nenhum par é confiável por estar na rede local: **mTLS obrigatório desde o dia 1**, com identidade criptográfica por instância e pareamento explícito com conferência de fingerprint. Não existe modo de desenvolvimento sem autenticação.
- Autorização por papel: cada peer só publica os tipos de evento compatíveis com o papel do seu certificado (`TSAPHAH`, `BINAH` ou `GADAR`).
- Menor privilégio: `Tsaphah` e `Binah` leem fontes públicas apenas por `GET`, com *allowlist* de domínios, somente HTTPS, sem redirecionamentos e com validação anti-SSRF. Toda escrita ou atuação externa é exclusiva do `Gadar`.
- A exclusividade de egress é imposta por defesa em profundidade, **sem `SecurityManager`**: JPMS, testes ArchUnit no build Maven e isolamento por processo/SO.
- Ações do `Gadar` que envolvam bloqueio, alertas públicos ou comunicação com órgãos oficiais exigem validação humana antes de serem definidas ou implementadas.
- Auditoria imutável com assinatura criptográfica.
- Credenciais, certificados e bancos locais nunca são versionados.

## Estrutura do repositório

```text
kataphyge/
├── docs/adr/                  # Registros de decisão arquitetural
├── kataphyge-core/
├── kataphyge-ui-common/
├── kataphyge-tsaphah-app/
├── kataphyge-binah-app/
└── kataphyge-gadar-app/
```

## Decisões arquiteturais

- [ADR 0001: Três desktops independentes e malha P2P local](docs/adr/0001-arquitetura-tres-desktops-e-malha-p2p.md)
- [ADR 0002: Isolamento de egress, hardening da ingestão pública e mTLS na malha P2P local](docs/adr/0002-seguranca-malha-p2p-e-hardening-ingestao.md)
- [ADR 0003: Eventos da malha, critérios LGPD e auditoria do Gadar](docs/adr/0003-eventos-malha-criterios-lgpd-e-auditoria.md)
