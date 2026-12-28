# ADR 0003: Eventos da malha, critérios LGPD e auditoria do Gadar

- **Status:** Aceito
- **Data:** 2026-12-26
- **Escopo:** contratos da malha P2P, tratamento LGPD no *Tsaphah* e *Binah*, auditoria imutável no *Gadar*
- **Relacionados:** [ADR 0001](0001-arquitetura-tres-desktops-e-malha-p2p.md), [ADR 0002](0002-seguranca-malha-p2p-e-hardening-ingestao.md)
- **Resolve:** pendências 2, 5 e 6 do ADR 0001

## Contexto

O ADR 0001 definiu três desktops independentes, bancos locais próprios e uma malha P2P autenticada por mTLS. Ele deixou pendentes o formato dos eventos, os critérios verificáveis de privacidade e o mecanismo de imutabilidade da auditoria. O ADR 0002 completou a base de segurança, com mTLS desde o dia 1, autorização por papel, exclusividade de egress e hardening da ingestão.

Este ADR fecha as pendências restantes sem alterar a arquitetura aprovada: a comunicação interna continua autenticada e autorizada; *Tsaphah* e *Binah* continuam sem escrita externa; e nenhuma atuação externa depende apenas de evento recebido pela malha.

## Decisão 1: contratos canônicos, versionamento e reconciliação da malha P2P

**Esta decisão resolve a pendência 2 do ADR 0001.**

### Fonte única no `kataphyge-core`

Os contratos de domínio, tipos compartilhados e contratos de mensagem da malha residem exclusivamente no módulo `kataphyge-core`, no pacote público `org.kataphyge.core.api`.

Os tipos compartilhados `TipoRisco` e `NivelPrevisibilidade` residem em `org.kataphyge.core.api`, junto aos contratos da malha. Contratos espaciais e demais tipos compartilhados também residem no `core.api`. Nenhuma mensagem P2P pode depender de tipos definidos em módulos de UI, aplicações desktop ou pacotes internos do `core`.

`kataphyge-ui-common` pode consumir os contratos compartilhados, mas não pode ser sua fonte autoritativa.

### Formato e serialização

Eventos da malha usam JSON UTF-8 canônico. O parser:

- rejeita campos desconhecidos de forma estrita, descarte explícito não é permitido;
- valida tipos, campos obrigatórios e limites antes do processamento;
- não aceita Java `ObjectInputStream`, serialização binária nativa Java ou qualquer representação binária nativa como formato de evento.

JSON canônico é necessário para que verificação, deduplicação e representações de hash sejam reproduzíveis. Quando houver assinatura ou hash sobre dados serializados, será usada essa representação canônica definida pelo contrato, com UTF-8, ordenação determinística de propriedades e ausência de números de ponto flutuante não definidos pelo esquema.

### Envelope canônico versionado

Todo evento publicado na malha possui o seguinte envelope:

| Campo | Tipo | Regra |
|---|---|---|
| `schemaVersion` | `MAJOR.MINOR` | Inicia em `1.0`; versões com `MAJOR` incompatível são rejeitadas |
| `eventId` | UUID | Identificador único do evento |
| `origemInstanciaId` | UUID | Instância emissora; validado contra o certificado mTLS do remetente |
| `papelOrigem` | enum | `TSAPHAH`, `BINAH` ou `GADAR`; validado contra o certificado mTLS conforme ADR 0002 |
| `tipoEvento` | identificador tipado | Deve pertencer ao catálogo versionado do `core` |
| `sequenciaLocal` | `long` | Monotônico dentro da instância de origem |
| `ocorridoEm` | ISO-8601 UTC | Momento de ocorrência registrado pelo emissor |
| `expiraEm` | ISO-8601 UTC | TTL operacional; eventos expirados não são reconcilhados |
| `payload` | objeto tipado | Conteúdo compatível com `tipoEvento` e sem PII estrutural |

Uma incompatibilidade de `MAJOR` em `schemaVersion` resulta em rejeição com log estruturado. `MINOR` só adiciona campos compatíveis com retrocompatibilidade; campos desconhecidos continuam proibidos pelo parser estrito até que uma versão compatível declare esses campos no contrato.

### Deduplicação, ordenação e reconciliação

Cada receptor identifica um evento pela chave composta `(origemInstanciaId, sequenciaLocal)` e pela confirmação de que o `eventId` não diverge. Essa combinação garante idempotência e deduplicação mesmo com retransmissões.

- A ordem causal é dada por `sequenciaLocal` dentro da mesma `origemInstanciaId`.
- A ordem visual usa `ocorridoEm` em UTC, com desempate determinístico por `(origemInstanciaId, sequenciaLocal)`.
- Cada desktop persiste localmente o último `sequenciaLocal` processado para cada `origemInstanciaId`.

Após reconectar por mTLS, o receptor envia ao emissor os cursores conhecidos por instância de origem. O emissor responde com o delta incremental dos eventos válidos, não expirados e ainda retidos desde esses cursores.

Se uma lacuna solicitada ultrapassar a janela de retenção operacional do emissor, o receptor recebe um snapshot consolidado do estado ativo e um novo cursor por instância representada no snapshot. Snapshots também são tipados, versionados e não contêm PII estrutural.

O receptor não aceita eventos cujo certificado ou papel seja incompatível com o envelope, cuja ordem causal viole o estado da instância ou cujo TTL esteja expirado.

## Decisão 2: critérios verificáveis de sanitização LGPD e prevenção de reidentificação

**Esta decisão resolve a pendência 5 do ADR 0001.**

### Tipagem sem PII

É proibida a existência estrutural nos DTOs e tabelas de `kataphyge-core`, `tsaphah` e `binah` de campos para:

- nome;
- CPF, RG ou outro documento pessoal;
- placa;
- telefone ou e-mail;
- IMEI;
- endereço MAC;
- IP de usuário final;
- ID de dispositivo ou identificador persistente de pessoa;
- biometria.

Qualquer novo campo passa por revisão explícita de minimização e deve ser rejeitado se introduzir PII ou um vetor indireto de identificação individual. Metadados de conexão podem existir somente para segurança e devem ser separados dos dados de produto, sem entrar em eventos ou agregados.

### Critérios objetivos para fluxos quantitativos no *Tsaphah*

Os fluxos quantitativos publicados na malha são agregados antes de persistir ou publicar:

1. **Granularidade espacial mínima:** célula agregada com dimensão/lado mínimo de **100 m**. Coordenadas brutas individuais são descartadas após a agregação; células menores não podem ser persistidas nem publicadas.
2. **Janela temporal mínima:** intervalo agregado de **1 minuto (60 s)**.
3. **Limiar mínimo de agregação:** k-anonimato com **k >= 5**. Células/janelas com contagem menor que 5 são suprimidas ou generalizadas sem contagem exata e sem vetor individual.

Os valores agregados devem incluir somente a contagem, a célula espacial geral, o intervalo e metadados não identificantes necessários. Essas regras são aplicadas antes da persistência e antes da publicação na malha.

### Critérios para eventos de risco no *Binah*

Eventos de risco são admissíveis somente quando representam fatos públicos, ambientais, viários ou estatísticos sem vínculo com pessoa natural identificável.

- Textos vindos de APIs externas passam por allowlist de campos e sanitização.
- Campos extras são descartados; payload recebido não é espelhado integralmente.
- Valores individuais ou identificadores não são admitidos apenas por serem aparentemente públicos.
- É proibido cruzamento automático entre camadas para perfilamento individual.

Uma nova fonte que apresente risco residual de reidentificação indireta continua sujeita a escalonamento humano obrigatório antes da ingestão. A aprovação humana deve considerar combinação de espaço, tempo, categoria, frequência e fontes externas, não apenas a ausência de nome ou CPF.

## Decisão 3: imutabilidade da auditoria no *Gadar*

**Esta decisão resolve a pendência 6 do ADR 0001.**

### Cadeia de hash append-only

Cada registro de auditoria no banco local do *Gadar* é append-only e contém:

- `seq` monotônico;
- `ocorridoEm` em UTC;
- metadados estruturados, nunca segredos ou PII;
- `hashAnterior`;
- `hashAtual`.

Para cumprir a autorização mTLS da malha, cada receptor também pode manter em sua própria cadeia
local os eventos de segurança `MALHA_AUTORIZACAO_NEGADA`, assinados pela identidade daquela
instância. Esses registros contêm somente identificador/papel do peer, tipo e motivo da violação;
payloads de negócio nunca são copiados para a auditoria. A cadeia operacional de decisões e ações
continua sob responsabilidade do *Gadar*.
O campo `peerInstanciaId` desses registros usa uma codificação determinística dos nibbles UUID
para letras (`0..9` tornam-se `g..p`, `a..f` permanecem letras), evitando falsos positivos do
filtro de telefone sem armazenar endereço ou identificador de pessoa.

O registro gênese usa `seq = 1` e uma âncora inicial fixa definida pela implementação. Os registros seguintes preservam `seq` contínuo e encadeiam o resultado calculado como:

`hashAtual = SHA-256(representacaoCanonicaDoRegistro || hashAnterior)`

A representação canônica do registro inclui os campos ordenados que sejam assináveis pelo modelo de auditoria, excluindo o próprio `hashAtual` e `assinatura`, mas incluindo `seq`, `ocorridoEm`, metadados estruturados e demais dados aprovados para auditoria. O resultado usa o algoritmo SHA-256 e representação binária canônica documentada pela implementação.

Na implementação do MVP, esses campos são serializados como JSON UTF-8 canônico, com chaves ordenadas. A âncora do primeiro registro é `SHA-256("KATAPHYGE-AUDITORIA-GENESIS-V1")`. Cada linha também conserva o certificado DER que assinou o registro, permitindo validar registros históricos após rotação de identidade. O checkpoint externo é comparado com o `seq` e o hash atuais, além da verificação da assinatura.

### Assinatura criptográfica com Bouncy Castle

Cada registro tem `hashAtual` assinado pela chave privada ECDSA P-256 da instância *Gadar*. A chave é protegida pelo keystore PKCS#12 definido na Decisão 5 do ADR 0002.

O banco grava:

- `assinatura`;
- `certificadoFingerprint`;
- a cadeia do certificado necessária à validação, quando não estiver disponível por outro meio já confiável.

O fingerprint identifica a chave/certificado usado no registro e não substitui a validação criptográfica da assinatura.

### Verificador automático de integridade

No boot do *Gadar* e sob demanda do operador, o verificador percorre integralmente a cadeia e valida:

- continuidade e monotonicidade de `seq`;
- correspondência de `hashAnterior`;
- recálculo do SHA-256 para cada registro;
- assinatura ECDSA P-256 contra o certificado identificado;
- consistência do certificadoFingerprint.

Qualquer quebra coloca o *Gadar* em estado de alerta e bloqueia atuações externas até intervenção humana. A intervenção deve preservar evidências do estado encontrado, registrar a verificação e não continuar silencia ou "consertar" registros.

### Checkpoint externo opcional

Para prever substituição ou apagamento integral do banco local H2, o *Gadar* pode exportar periodicamente um checkpoint assinado contendo `seq`, `hashAtual`, `timestamp` e `assinatura`.

O checkpoint é armazenado em local externo separado do banco: arquivo WORM, mídia externa ou órgão destinatário. Em substituição integral do banco local, a ausência ou divergência do último checkpoint torna a substituição detectável. O checkpoint não contém PII nem segredos.

## Consequências

**Positivas:**

- Contratos da malha ficam reproduzíveis, versionados e centralizados no `kataphyge-core`.
- Reconexão suporta continuidade e deduplicação sem ponto central obrigatório.
- Os critérios LGPD tornam-se verificáveis em implementação e testes.
- A auditoria detecta alteração, reinserção, troca e remoção de registros, inclusive com verificação independente.

**Limitações e custos aceitos:**

- A agregação mínima de 1 minuto introduz latência operacional nos fluxos quantitativos por privacidade.
- Células/janelas com menos de 5 observações são suprimidas ou generalizadas, reduzindo granularidade em áreas ou períodos vazios.
- A ordenação visual depende de sincronismo confiável de relógio NTP/UTC entre dispositivos.
- A janela de retenção para delta é finita; lacunas maiores exigem snapshot consolidado.
- O MVP pode manter checkpoint externo manual e semestral, aceitando que substituição integral anterior ao checkpoint possa não ser detectada até a próxima exportação.
- O checkpoint externo protege contra troca/apagamento do banco somente na medida da integridade e separação do armazenamento escolhido.

## Riscos residuais

- DNS, rede local e revogação continuam sujeitos às decisões e mitigações do ADR 0002.
- A versão `MINOR` não deve ser usada para introduzir campos necessários à semântica sem compatibilidade explícita.
- A agregação k-anonimato não elimina todo risco de reidentificação indireta.
- A assinatura individual não impede que um atacante com acesso ao banco e à chave do Gadar produza outra cadeia íntegra; por isso o checkpoint externo separado é necessário para detecção forte.
- Uma falha de integridade é um incidente operacional que exige intervenção humana e não deve ser resolvida silenciosamente.
