# ADR 0001: Arquitetura de três desktops independentes e malha P2P local

- **Status:** Aceito
- **Data:** 2026-12-17 (atualizado em 2026-12-18 com referências ao ADR 0002)
- **Escopo:** ecossistema Kataphyge (Tsaphah, Binah, Gadar, core, ui-common)

## Contexto

O Kataphyge reúne três responsabilidades distintas: monitorar fluxos urbanos (*Tsaphah*), analisar riscos (*Binah*) e simular e agir preventivamente (*Gadar*). Elas têm operadores, perfis de falha e níveis de risco diferentes. O MVP admite apenas dados públicos, abertos e anonimizados; PII é proibida.

## Decisão

### (a) Três aplicativos desktop separados

Cada responsabilidade será uma aplicação desktop própria, com banco local próprio (H2 + H2GIS), porque:

- **Operação por especialistas distintos:** cada aplicação pode ser usada por uma pessoa ou equipe diferente, em janelas ou dispositivos separados.
- **Tolerância a falhas:** a queda ou o fechamento de uma aplicação não interrompe as outras duas.
- **Deploy independente:** cada aplicação pode ser distribuída, atualizada e revertida sem reinstalar as demais.

### (b) Integração P2P/local via HTTP/WebSocket, sem acoplamento

- As aplicações abertas simultaneamente, no mesmo dispositivo ou na rede local, formam uma malha P2P e trocam eventos e snapshots por HTTP/WebSocket **autenticado por mTLS, obrigatório desde o primeiro dia** (ver [ADR 0002](0002-seguranca-malha-p2p-e-hardening-ingestao.md), Decisão 3).
- Nenhuma aplicação depende de outra para iniciar ou para executar sua função principal.
- Nenhuma aplicação acessa o banco de dados de outra. A integração ocorre somente por contratos de mensagem.
- A ausência de um par é um estado normal de operação.

### (c) Modelo B de ingestão e exclusividade de egress

- *Tsaphah* e *Binah* podem consultar fontes públicas abertas e anonimizadas **somente em leitura (`GET`)**, por meio de um wrapper controlado no `kataphyge-core`, com *allowlist* de domínios e sanitização LGPD obrigatória na entrada. O hardening desse cliente está em [ADR 0002](0002-seguranca-malha-p2p-e-hardening-ingestao.md), Decisão 2.
- **Qualquer escrita ou atuação externa é exclusiva do *Gadar*** (órgãos de segurança, Defesa Civil, alertas, atuadores), com auditoria criptográfica imutável.
- O tráfego interno da malha Kataphyge não é considerado egress externo.

## Alternativas consideradas

| Alternativa | Motivo para não adotar |
|---|---|
| Desktop único monolítico | Acopla operadores, falhas e releases; amplia a superfície com privilégio de atuação externa |
| Servidor central obrigatório | Cria ponto único de falha e elimina a operação local autônoma |
| Todo acesso externo via Gadar | Tsaphah e Binah deixariam de funcionar sozinhos sempre que o Gadar estivesse fechado |

## Consequências

**Positivas:** isolamento de falhas, ciclos de release independentes e privilégio de atuação externa concentrado em um único módulo.

**Custos:** três empacotamentos para manter; necessidade de versionar os contratos de mensagem; consistência eventual entre os bancos locais; maior esforço de testes de integração.

## Riscos e pontos em aberto

As pendências 1, 3 e 4 foram **resolvidas** pelo [ADR 0002](0002-seguranca-malha-p2p-e-hardening-ingestao.md). As pendências 2, 5 e 6 **seguem em aberto** para ADRs futuros.

1. ~~Descoberta de pares, autenticação mútua e gestão de chaves na malha.~~ **Resolvida pelo ADR 0002, Decisão 3** (mTLS desde o dia 1, identidade por instância e pareamento com confirmação humana).
2. Formato e versionamento de eventos e snapshots, incluindo deduplicação, ordenação e reconciliação após desconexão. **Em aberto.**
3. ~~Proteção contra evasão da allowlist (redirects, DNS rebinding) e exfiltração por query string.~~ **Resolvida pelo ADR 0002, Decisão 2**, com o risco residual de *DNS pinning* documentado lá.
4. ~~Imposição técnica da exclusividade de egress.~~ **Resolvida pelo ADR 0002, Decisão 1.** O Java Security Manager está depreciado para remoção desde o Java 17 (JEP 411) e **não é usado** pelo projeto; a imposição se dá por JPMS, testes ArchUnit no build e isolamento por processo/SO.
5. Critérios verificáveis de sanitização LGPD e de anonimização, incluindo risco de reidentificação ao cruzar fontes. **Parcialmente endereçada:** o ADR 0002 torna o filtro obrigatório, mas os critérios e limiares seguem em aberto.
6. Mecanismo de imutabilidade da auditoria. Assinatura isolada não impede remoção de registros; avaliar encadeamento por hash e ancoragem externa. **Em aberto.**
