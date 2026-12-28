# ADR 0002: Isolamento de egress, hardening da ingestão pública e mTLS na malha P2P local

- **Status:** Aceito
- **Data:** 2026-12-18 (revisão 2 em 2026-12-19: Decisões 4 a 6; referências atualizadas em 2026-12-26 pelo ADR 0003)
- **Escopo:** `kataphyge-core`, `kataphyge-tsaphah-app`, `kataphyge-binah-app`, `kataphyge-gadar-app`
- **Resolve:** pendências 1, 3 e 4 do [ADR 0001](0001-arquitetura-tres-desktops-e-malha-p2p.md)
- **Relacionado:** [ADR 0001](0001-arquitetura-tres-desktops-e-malha-p2p.md)

## Contexto

O ADR 0001 estabeleceu três desktops independentes, ingestão pública somente leitura (Modelo B) em *Tsaphah* e *Binah*, e exclusividade de egress externo ativo no *Gadar*. Ele deixou em aberto **como** impor essas regras tecnicamente. Três fatos motivam este ADR:

1. O Java Security Manager está depreciado para remoção desde o Java 17 (JEP 411) e não é um mecanismo disponível para o projeto. Nenhuma decisão do Kataphyge pode depender dele.
2. JPMS isola o acesso a pacotes, mas não impede que um módulo abra conexões de rede usando APIs do `java.base` (por exemplo `java.net.Socket`).
3. `GET` não é inofensivo: dados internos podem sair por query string, e um cliente HTTP que segue redirecionamentos ou resolve DNS sem controle é vetor de SSRF.

O MVP admite **apenas dados públicos, abertos e anonimizados**. PII é proibida (ver README e ADR 0001). Nada neste ADR autoriza exceção a isso.

## Decisão 1: isolamento de egress sem `SecurityManager`

Este projeto **não usa, não configura e não depende conceitualmente** do `SecurityManager`: não há `System.setSecurityManager`, política `java.policy`, `-Djava.security.manager` nem raciocínio de segurança que pressuponha sua existência. A exclusividade de egress do *Gadar* é obtida por **defesa em profundidade em três camadas**, cada uma cobrindo falhas das outras.

### Camada 1: tempo de compilação (JPMS)

- O cliente de rede (ingestão pública e transporte da malha) e os contratos ficam **encapsulados em `kataphyge-core`**. O `module-info.java` do core exporta apenas pacotes de API/contratos. Os pacotes com a implementação de rede **não são exportados**, e o core **não expõe `HttpClient`, `Socket` nem equivalentes brutos** em sua API pública.
- **Conectores de atuação externa e cofre de credenciais externos** residem exclusivamente em `kataphyge-gadar-app`, em pacotes não exportados.
- Os `module-info.java` de *Tsaphah* e *Binah* **não declaram `requires java.net.http`** nem `requires` sobre o módulo do *Gadar*. Tentar usar `java.net.http.*` ou pacotes do *Gadar* nesses módulos falha na compilação.
- Limite conhecido: `java.net.Socket`, `java.net.URL` e `java.nio.channels` pertencem ao `java.base`, sempre legível. A Camada 1 não os bloqueia; é a Camada 2 que o faz.

### Camada 2: build/CI (ArchUnit)

Testes ArchUnit executados no build Maven **quebram o build** quando violados. Aplicam-se a `kataphyge-tsaphah-app` e `kataphyge-binah-app`:

| Regra | Proíbe |
|---|---|
| Sem cliente HTTP direto | Qualquer acesso a `java.net.http.*`, em especial `HttpClient` |
| Sem sockets diretos | `java.net.Socket`, `ServerSocket`, `DatagramSocket` |
| Sem abertura de URL | `java.net.URL.openConnection()` / `openStream()`, `HttpURLConnection`, `URLConnection` |
| Sem pacotes internos do *Gadar* | Qualquer referência a pacotes de `org.kataphyge.gadar` |

Regras adicionais adotadas para fechar rotas equivalentes:

- `java.nio.channels` de rede (`SocketChannel`, `ServerSocketChannel`, `DatagramChannel`, `AsynchronousSocketChannel`) e `javax.net.ssl.SSLSocket*`;
- `ProcessBuilder` e `Runtime.exec` (evita chamar `curl` ou similar);
- reflexão que viole encapsulamento ou alcance outros módulos Kataphyge (regra refinada na Decisão 6);
- `maven-enforcer` com lista de dependências proibidas, para impedir bibliotecas de terceiros que tragam rede para dentro de *Tsaphah*/*Binah*.

Regra complementar para o *Gadar*: o transporte da malha e o cliente de ingestão só podem ser acessados pelo que o core exporta.

**Limites conhecidos:** ArchUnit analisa bytecode do projeto; não vê código nativo (JNI) nem tráfego gerado fora da JVM, como o do `WebView` (ver Riscos). A Camada 3 existe por isso.

### Camada 3: runtime (SO / processo)

- Como cada desktop é um **processo independente com executável próprio**, em produção é possível aplicar **regras de firewall por executável**: *Tsaphah* e *Binah* ficam restritos a saída HTTPS para a internet e ao tráfego da malha; apenas o *Gadar* recebe permissão para os destinos de integração externa.
- *Tsaphah* e *Binah* **não possuem credenciais de sistemas externos nem PII**. Mesmo comprometidos, não há segredo de atuação a roubar nem canal autorizado para comandar sistemas externos.
- Cada app usa **diretório de dados e keystore próprios**, com permissões restritas ao usuário do SO.
- As regras de firewall são configuradas pelo operador no ambiente; o projeto fornecerá orientação, não imposição por código. Sem elas, as Camadas 1 e 2 seguem valendo, mas a Camada 3 deixa de ser uma barreira independente.

## Decisão 2: hardening do cliente de ingestão pública (Modelo B, em `kataphyge-core`)

Todo acesso a fontes públicas externas passa por **um único cliente controlado**, em `kataphyge-core`. Não existe outro caminho para *Tsaphah* e *Binah*.

### 2.1 Protocolo e redirecionamentos

- **Somente HTTPS.** HTTP plano é rejeitado antes de qualquer conexão. Validação de certificado e de nome de host do TLS permanece **sempre ativa**; é proibido desabilitá-la ou usar `TrustManager` permissivo.
- **Redirecionamentos proibidos:** `HttpClient.Redirect.NEVER`. Uma resposta 3xx é tratada como erro e registrada. Se uma fonte mudar de endereço, o catálogo é atualizado manualmente e revisado.
- Sem proxy implícito, sem cookies, sem credenciais de autenticação e sem cabeçalhos derivados de dados internos. O `User-Agent` é fixo e não carrega identificador de instância.
- Somente método `GET`.

### 2.2 Validação pré-conexão após resolução DNS (anti-SSRF)

Para cada requisição, após validar esquema e host contra a allowlist:

1. O host deve ser um nome da allowlist. **Literais de IP são rejeitados.**
2. Resolver o nome e obter **todos** os endereços. Se **qualquer um** pertencer a faixa proibida, a requisição é abortada.
3. Faixas bloqueadas, no mínimo:
   - IPv4: `0.0.0.0/8`, `10.0.0.0/8`, `100.64.0.0/10`, `127.0.0.0/8`, `169.254.0.0/16`, `172.16.0.0/12`, `192.0.0.0/24`, `192.168.0.0/16`, `198.18.0.0/15`, faixas de documentação, multicast `224.0.0.0/4`, reservada `240.0.0.0/4` e broadcast;
   - IPv6: `::` e `::1`, link-local `fe80::/10`, ULA `fc00::/7`, multicast `ff00::/8`, faixa de documentação, e **endereços IPv4-mapeados/embutidos** (`::ffff:0:0/96`, NAT64, 6to4), nos quais o IPv4 embutido é validado pelas regras acima.
4. Somente então a requisição é enviada.

**Limitação nativa do `java.net.http.HttpClient`:** ele **não permite fixar (pin) o IP** validado. A conexão resolve o nome por conta própria, o que abre uma janela entre a validação e a conexão (*DNS rebinding* / TOCTOU). Não há como eliminá-la apenas com esse cliente.

**Estratégia adotada (mitigação em camadas, risco residual aceito):**

- validação prévia imediatamente antes de cada requisição, sem reutilizar resultados antigos;
- `networkaddress.cache.ttl` definido de forma explícita e curta, para que a validação e a conexão tendam a usar a mesma resolução em cache;
- **allowlist estrita** de domínios por correspondência exata (sem curinga, sem subdomínios implícitos);
- validação de certificado TLS por nome: um servidor interno raramente apresenta certificado válido para o nome público da fonte;
- timeouts e limites de tamanho (2.4);
- firewall por executável na Camada 3, bloqueando saída de *Tsaphah*/*Binah* para faixas privadas, exceto os peers da malha;
- **a avaliar em spike técnico:** resolvedor customizado via SPI de resolução de endereços do Java 18+ (JEP 418), que filtraria endereços já na resolução usada pelo cliente. É global ao processo e pode conflitar com peers da malha referenciados por nome de host; por isso **não faz parte desta decisão**.

### 2.3 Prevenção de exfiltração por query string

- Existe um **catálogo fechado de fontes**. Cada entrada define host exato, caminho e **template de URL estático**, com nomes de parâmetros fixos.
- Os valores dos parâmetros são **estritamente tipados e quantizados**: índice de célula de grade espacial, janela temporal alinhada a intervalos fixos, valores de enumeração. Valores fora do domínio são rejeitados.
- É **proibida a concatenação de texto livre ou de dados internos** em host, caminho, query string ou cabeçalhos. A URL é montada somente por construtor tipado do catálogo.
- Testes verificam o catálogo: todo host em HTTPS, sem curinga, sem IP literal.
- **Adicionar uma fonte exige validação humana** quanto à natureza pública e à anonimização (regra de escalonamento do projeto) e revisão de código.
- **Risco residual aceito:** mesmo quantizada, a célula consultada revela à fonte a área de interesse do operador. Isso é metadado de uso, não PII, e fica restrito a fontes públicas aprovadas.

### 2.4 Limites defensivos e sanitização LGPD

- **Tamanho máximo de payload** por fonte, aplicado na leitura em *streaming* com corte. Não se confia em `Content-Length`. Para respostas comprimidas, o limite vale também após a descompressão.
- **Timeout de conexão** e **timeout de requisição** configurados. O timeout de requisição do `HttpClient` não garante limitar a leitura completa do corpo; por isso é imposto também um **prazo total** por requisição, com cancelamento.
- Validação de `Content-Type` esperado e de esquema do corpo; campos desconhecidos são descartados.
- **Filtro sanitizador LGPD obrigatório**, posicionado antes de qualquer persistência ou publicação de evento na malha: mantém apenas campos previstos no esquema da fonte, rejeita registros com campos que possam identificar pessoa e aplica agregação mínima definida por fonte. O limiar de agregação será definido com o responsável por LGPD. Dado que não passa pelo filtro **não é persistido nem publicado**.

## Decisão 3: segurança da malha P2P/local HTTP/WebSocket (mTLS desde o dia 1)

### 3.1 Transporte

- Toda comunicação entre instâncias usa **HTTPS e WSS com mTLS**, **TLS 1.3 preferencial** (TLS 1.2 apenas como piso, se inevitável).
- Isso vale **tanto entre dispositivos na LAN quanto entre janelas na mesma máquina (`localhost`)**.
- **Não existe modo sem mTLS, nem modo "dev sem autenticação".** Não haverá flag, variável de ambiente, perfil ou build que desabilite TLS, a exigência de certificado de cliente ou a verificação de identidade do peer. Qualquer proposta nesse sentido exige novo ADR.
- O servidor exige certificado de cliente. A autenticação ocorre no handshake e a identidade do peer vem **do certificado, nunca de campo do payload**.
- O listener da malha, por padrão, escuta apenas em loopback. Escutar em interface de LAN exige configuração explícita do operador. Não há porta fixa de produção definida neste ADR.

### 3.2 Identidade criptográfica por instância

- No **primeiro boot**, cada app gera, usando **Bouncy Castle**, seu próprio par de chaves e um **certificado X.509 autoassinado**.
- **Algoritmo:** ECDSA P-256. Ed25519 fica como alternativa a reavaliar após confirmação de suporte em TLS na versão de JDK adotada.
- O certificado contém, como atributos verificáveis:
  - o **identificador da instância** (UUID gerado no primeiro boot);
  - o **papel na tríade**: `TSAPHAH`, `BINAH` ou `GADAR`.

  Ambos são codificados como URNs em *Subject Alternative Name* (formato exato a fixar na implementação).
- A **chave privada nunca é compartilhada entre os três módulos**, mesmo na mesma máquina. Cada app tem keystore próprio, em diretório de dados do app, fora do repositório (os padrões do `.gitignore` já bloqueiam `*.p12`, `*.pfx`, `*.jks`, `*.key`, `*.pem`), com permissões restritas ao usuário do SO.
- **Proteção da chave:** keystore PKCS#12 protegido por segredo que não fica no código nem em arquivo de configuração. A origem do segredo está definida na **Decisão 5** (senha do operador no MVP, com evolução prevista para o cofre do SO).
- A confiança não se baseia em CA nem em nome de host. O que identifica o peer é o **certificado fixado (pinned) no truststore local**; a verificação de nome de host é substituída pela verificação do certificado fixado e do papel esperado.
- Renovar o certificado muda o fingerprint e **exige novo pareamento**.

### 3.3 Descoberta e pareamento (TOFU com confirmação humana)

- Cada app mantém uma **lista explícita de peers**: `host:porta` mais **papel esperado**. Um peer só é aceito se o certificado apresentado for o fixado no truststore **e** o papel no certificado coincidir com o papel esperado.
- **mDNS ou descoberta local**, se existir no futuro, será apenas **sugestão visual**. **Nunca** confere confiança automática.
- **Fluxo de pareamento:**
  1. O operador inicia o pareamento de forma explícita, informando `host:porta` e o papel esperado. A janela de pareamento é limitada no tempo.
  2. Realiza-se um handshake TLS em que ambos os lados apresentam seus certificados. O canal de pareamento **não transporta nenhum evento**; ele apenas expõe o certificado.
  3. Cada app exibe o **fingerprint SHA-256** do certificado do outro e o do próprio.
  4. O operador **confere os fingerprints nas duas telas**, por canal independente (presencialmente ou por outro meio), e confirma explicitamente em **ambos** os lados.
  5. Só após a confirmação o certificado entra no **truststore local** e o peer na lista. Sem confirmação, o certificado é descartado.
- O handshake de pareamento ainda usa TLS com certificado de cliente; o que fica **diferido** é apenas a decisão de confiança, tomada pelo humano. Não é um modo sem mTLS e nenhum dado de negócio trafega nele.
- No transporte JDK 21, o listener operacional com pinning e o listener de pareamento com validação estrutural usam portas distintas e contíguas: a porta de pareamento é a porta operacional + 1. Ambos exigem certificado de cliente; somente o listener operacional aceita certificados já fixados.
- **Revogação/remoção:** o operador remove o peer da lista e o certificado do truststore. As conexões ativas daquele peer são encerradas imediatamente e o fingerprint entra em lista de bloqueio local. Não há CA nem CRL central, portanto **a revogação é local e deve ser feita em cada peer**. A remoção é registrada na auditoria. Se uma instância for comprometida, suas chaves são regeneradas e o pareamento refeito.

### 3.4 Autorização por papel (menor privilégio)

O papel vem do certificado e **restringe quais tipos de evento o peer pode publicar**, conforme o catálogo de contratos do core:

| Papel no certificado | Pode publicar | Não pode publicar |
|---|---|---|
| `TSAPHAH` | Eventos de fluxo de movimentação | Eventos de risco do `BINAH`; ações ou estados do `GADAR` |
| `BINAH` | Eventos de risco, incidentes e danos | Eventos de fluxo do `TSAPHAH`; ações ou estados do `GADAR` |
| `GADAR` | Eventos de simulação, estado de ações e auditoria | Eventos de fluxo ou de risco originais |

- A verificação ocorre **no receptor, a cada mensagem**, e não só no handshake (inclusive em WebSocket).
- **Evento fora do papel é descartado e auditado.** O registro de auditoria guarda metadados (peer, papel, tipo, horário), **sem persistir o payload**.
- Nenhum evento recebido pela malha dispara, por si só, ação externa. Qualquer bloqueio, alerta público ou comunicação com órgão oficial no *Gadar* segue exigindo validação humana (README e regras do projeto).

## Resolução das pendências do ADR 0001

| Pendência do ADR 0001 | Situação | Onde |
|---|---|---|
| 1. Descoberta de pares, autenticação mútua e chaves | Resolvida | Decisão 3 |
| 3. Evasão da allowlist, redirects, DNS rebinding, exfiltração por query string | Resolvida, com risco residual de DNS pinning documentado | Decisão 2 |
| 4. Imposição técnica da exclusividade de egress sem `SecurityManager` | Resolvida | Decisão 1 |
| 2. Formato e versionamento de eventos, deduplicação, ordenação | Resolvida | [ADR 0003](0003-eventos-malha-criterios-lgpd-e-auditoria.md), Decisão 1 |
| 5. Critérios verificáveis de sanitização LGPD e anonimização | Resolvida | [ADR 0003](0003-eventos-malha-criterios-lgpd-e-auditoria.md), Decisão 2 |
| 6. Imutabilidade da auditoria | Resolvida | [ADR 0003](0003-eventos-malha-criterios-lgpd-e-auditoria.md), Decisão 3 |

## Consequências

**Positivas:** a exclusividade de egress passa a ter verificação automática no build e uma barreira independente no SO; a ingestão pública tem superfície reduzida e auditável; toda comunicação interna é autenticada e autorizada por papel, mesmo em `localhost`.

**Custos e riscos aceitos:**

1. **Impacto de UX no primeiro setup.** Cada par de instâncias precisa de pareamento com conferência de fingerprint. Com 3 apps são até 3 pares por ambiente. **Mitigação:** assistente de pareamento guiado, com fingerprint em formato legível e agrupado; pareamento persistido, de modo que só se repete na renovação de certificado ou revogação; documentação de operação; descoberta local, quando existir, apenas preenche `host:porta` sugerido.
2. **Sem modo de desenvolvimento simplificado.** Desenvolvedores também fazem o pareamento. **Mitigação:** ferramenta de pareamento reutilizável e documentada, sem enfraquecer a regra.
3. **DNS rebinding não é totalmente eliminado** com `java.net.http.HttpClient` (Decisão 2). Aceito, com as mitigações listadas.
4. **Revogação local e manual**, sem CA central. Aceito para o MVP.
5. **Tráfego do `WebView` fica fora das Camadas 1 e 2.** O POC validou que o JavaFX 21 WebView no Windows não disponibiliza WebGL. O motor cartográfico oficial do MVP é OpenLayers em Canvas 2D. O `WebView` permanece restrito à origem loopback e nunca acessa a internet. O modo assistido OSM é opt-in, desligado por padrão, e o proxy/cache do `kataphyge-core` aplica o Modelo B; quando ativado, os índices dos tiles revelam a região consultada ao provedor público, conforme risco OPSEC aceito na Decisão 4.
6. **ArchUnit não detecta código nativo.** A Camada 3 é a barreira para esse caso.
7. **Camada 3 depende do operador** configurar o firewall.
8. **Fonte do segredo do keystore:** decidida na Decisão 5. O custo no MVP é digitar a senha a cada boot.

## Decisão 4: `WebView` e OpenLayers Canvas 2D com CSP estrita e estratégia offline-first

- O mapa é exibido em um `WebView` do JavaFX que **só carrega conteúdo servido por um servidor HTTP embarcado em `127.0.0.1`** (`InetAddress.getLoopbackAddress()`), porta efêmera. É **proibido** fazer bind em `0.0.0.0` ou em qualquer interface de LAN.
- O servidor entrega os recursos estáticos do mapa e tiles, somente por `GET`, sem listagem de diretório. Tiles são lidos de diretório local ou ZIP offline no formato `{z}/{x}/{y}.png`/`.webp`; caminhos são validados e arquivos ZIP nunca são extraídos. Dados de negócio **não** trafegam por esse servidor; vão pela ponte Java ↔ JS do `WebEngine`.
- Toda resposta leva cabeçalho **`Content-Security-Policy` restritivo**. A política parte de `default-src 'none'`, libera a própria origem (`'self'`) e permite `data:` apenas em `img-src` para imagens inline de diagnóstico. **É proibido** liberar `*`, `unsafe-inline` ou origens `http:`/`https:` externas. O conjunto exato de diretivas é validado no POC.
- **Zero requisições externas pelo `WebView`.** O OpenLayers 10.11.0 em Canvas 2D solicita tiles exclusivamente à origem local. O operador pode optar explicitamente por uma base OSM assistida: o servidor local consulta o proxy controlado do `kataphyge-core`, que aplica o Modelo B da Decisão 2 e mantém cache persistente no perfil do usuário. A opção fica **desligada por padrão**; sem opt-in, somente o pacote offline escolhido e o cache existente são consultados.
- **Adenda aprovada pelo operador — Base Cartográfica Online Assistida (opt-in).** O proxy só aceita tiles XYZ PNG do host exato `tile.openstreetmap.org`, valida `{z}/{x}/{y}`, DNS e conteúdo, e nunca segue redirecionamentos. A CSP e o bloqueio de navegação do `WebView` permanecem fechados para qualquer host externo: a única origem carregada pelo browser continua sendo `127.0.0.1`. Ao ativar a opção, os índices de tile `{z}/{x}/{y}` pedidos revelam ao provedor público a região cartográfica consultada; esse risco OPSEC é aceito exclusivamente enquanto o modo online estiver ligado.
- Navegação do `WebView` para fora da origem local é bloqueada.
- **Somente `kataphyge-ui-common` declara `requires jdk.httpserver`.** *Tsaphah* e *Binah* não.

**Decisão confirmada pelo POC:** no Windows, o JavaFX 21 WebView reportou WebGL indisponível. OpenLayers 10.11.0 com Canvas 2D renderizou os vetores e os métodos de ponto testados, portanto esse é o motor cartográfico oficial do MVP. A ausência de WebGL não exige JCEF, WebView2 ou dependências nativas.

## Decisão 5: segredo do keystore (modelo híbrido)

- **MVP:** a chave que protege o keystore PKCS#12 é **derivada de uma senha digitada pelo operador no boot**, em Java puro com Bouncy Castle, **sem dependências nativas (JNA/JNI)** nesta etapa. A derivação usa função de custo de memória/CPU (parâmetros definidos na implementação e conferidos contra recomendações vigentes).
- **Parâmetros do MVP:** senha mínima de 12 caracteres, PBKDF2-HMAC-SHA-256 com 600.000 iterações e salt aleatório de 16 bytes, persistido em sidecar protegido ao lado do `.p12`. A saída derivada e os buffers temporários são apagados após carregar/gravar o keystore.
- A obtenção do segredo é **encapsulada por uma interface** do `kataphyge-core`, para permitir evolução futura ao cofre do SO (Windows Credential Manager/DPAPI) sem alterar o restante do código.
- No **Gadar**, a **senha do operador permanece obrigatória**, mesmo depois que *Tsaphah* e *Binah* puderem usar o cofre do SO.
- A senha é tratada como `char[]`, apagada da memória após o uso, e **nunca** é registrada em log, persistida ou enviada pela rede.

## Decisão 6: refino das regras ArchUnit e do `maven-enforcer`

Mantêm-se os bloqueios de: canais NIO de rede (`SocketChannel` e equivalentes), `ProcessBuilder`/`Runtime.exec`, `java.net.http`, sockets, abertura de URL e pacotes do *Gadar*; e a lista de dependências proibidas no `maven-enforcer`.

A regra de reflexão deixa de ser um bloqueio total:

- **Permitida:** reflexão legítima do JavaFX e do JUnit dentro do próprio módulo.
- **Proibida:** `setAccessible`/`trySetAccessible`; `Module.addOpens`, `addExports` e `addReads`; `MethodHandles.privateLookupIn`; e carregamento de classes por nome (`Class.forName`, `ClassLoader.loadClass`), que é a forma de alcançar classes de outros módulos Kataphyge sem referência estática. Isso vale em especial para `core` e `gadar`.
- *Tsaphah* e *Binah* só podem depender do pacote de API exportado do `core`, não de seus pacotes internos.
- O código do POC em `kataphyge-ui-common` deve passar nas regras aplicáveis sem falsos positivos.
- Para evitar regras que nunca falham, o build inclui **testes negativos**: uma classe de teste que viola a regra de propósito deve ser detectada.
