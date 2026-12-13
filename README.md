<h1 align="center">
  <img src=".github/icon.png" alt="Stheno icon" width="96"><br>
  Stheno
</h1>

<h3 align="center">
  The business side of Peppol, for Spring Boot.<br>
  Receives, checks and confirms. Never transmits.
</h3>

<p align="center">
  For the ERP, billing or accounting application behind a Peppol Access Point:<br>
  identifier checks, lookups, an inbound endpoint with handlers, acknowledgements and a fake Access Point for your tests.
</p>

<p align="center">
  <a href="https://central.sonatype.com/artifact/io.github.b077as/stheno-spring-boot-starter"><img alt="Maven Central" src="https://img.shields.io/maven-central/v/io.github.b077as/stheno-spring-boot-starter?label=Maven%20Central&color=C71A36"></a>
  <img alt="Java 21" src="https://img.shields.io/badge/Java-21-orange?logo=openjdk&logoColor=white">
  <img alt="Spring Boot 4" src="https://img.shields.io/badge/Spring%20Boot-4-6DB33F?logo=springboot&logoColor=white">
  <img alt="Peppol Envelope 2.0.2 | MLS 1.1" src="https://img.shields.io/badge/Peppol-Envelope%202.0.2%20%7C%20MLS%201.1-17806F">
  <a href="https://github.com/phax/phoss-ap"><img alt="Access Point: phoss-ap 0.13+" src="https://img.shields.io/badge/Access%20Point-phoss--ap%200.13%2B-0D4A40"></a>
  <img alt="License: Apache 2.0" src="https://img.shields.io/badge/License-Apache%202.0-blue">
  <img alt="Status: early" src="https://img.shields.io/badge/status-early-E8A200">
</p>

---

Peppol integration for business applications (ERP, billing, accounting) that sit behind a Peppol Access Point. Stheno **receives,
checks and confirms**; it never transmits documents (it is not an Access Point and does not speak AS4).

- **Inbound**: an endpoint your Access Point forwards documents to, duplicate detection, routing to your `@PeppolInboundHandler`
  methods, background processing with retries.
- **Acknowledgements to your Access Point** (each switchable): the receiver country for Peppol Reporting, and the Message Level
  Status verdict (`AP` / `AB` / `RE` with issues) from which the Access Point builds the MLS.
- **MLS answers** to documents you sent, parsed, to your `@PeppolMlsHandler`, and a [delivery tracker](#following-what-you-sent)
  that turns them into the status of each document.
- **Invoice Responses** (T111): the buyer's answers to your invoices, read and handed to your `@PeppolInvoiceResponseHandler`, and
  [followed per invoice](#what-the-buyer-says-invoice-responses) from "received" to "paid".
- **Checks**: Peppol identifiers (also as Bean Validation annotations), document validation with the official rule sets, cached
  "can this participant receive this document?" lookups.
- **Building**: Peppol envelopes (SBDH 2.0.2) and Invoice Responses, prefilled from the invoice you answer, to hand to your Access
  Point yourself.
- **Testing**: a fake Access Point that behaves like phoss-ap. No certificates, no network.

Built on Philip Helger's peppol-commons, phive and ddd. First supported Access Point: [phoss-ap](https://github.com/phax/phoss-ap)
0.13+ (HTTP forwarding, checked up to 0.15). Java 21, Spring Boot 4. Licence: Apache 2.0. Status: early (0.x), see the [changelog](CHANGELOG.md).

## Modules

| Module | What |
|---|---|
| `stheno-core` | Everything without Spring (usable on its own) |
| `stheno-spring-boot-starter` | Auto-configuration, endpoint, annotations, events, metrics, health |
| `stheno-test` | `FakeAccessPoint` and a valid sample BIS 3 invoice for your tests |

```xml
<dependency>
  <groupId>io.github.b077as</groupId>
  <artifactId>stheno-spring-boot-starter</artifactId>
  <version>0.2.1</version>
</dependency>
<dependency>
  <groupId>io.github.b077as</groupId>
  <artifactId>stheno-test</artifactId>
  <version>0.2.1</version>
  <scope>test</scope>
</dependency>
```

Optional features switch on when you add their libraries (and set `enabled`):

| Feature | Add | Property |
|---|---|---|
| Lookups | `com.helger.peppol:peppol-smp-client` | `stheno.lookup.enabled=true` |
| Validation | `com.helger.phive:phive-xml` (13.x), `com.helger.phive.rules:phive-rules-peppol` (5.x), `com.helger:ddd` (1.x) | `stheno.validation.enabled=true` |
| Bean Validation annotations | `jakarta.validation-api` + an implementation (Spring Boot's `spring-boot-starter-validation`) | |
| JDBC duplicate store (several nodes) | a `DataSource` bean | `stheno.inbound.store=jdbc` |

## Handling documents

```java
@Component
class InvoiceInbox {

    @PeppolInboundHandler(documentType =
        "urn:oasis:names:specification:ubl:schema:xsd:Invoice-2::Invoice##urn:cen.eu:en16931:2017#compliant#urn:fdc:peppol.eu:2017:poacc:billing:3.0::2.1")
    InboundOutcome invoice(InboundDocument doc) {
        ValidationReport report = validator.validate(doc);   // a DocumentValidator bean, stheno.validation.enabled=true
        if (!report.isValid()) {
            return InboundOutcome.rejected("Invalid invoice", report.toMlsIssues());   // technical fault: MLS RE
        }
        store(doc);                             // throw if you cannot store it now: it is retried
        return InboundOutcome.accepted("DK");   // receiver (C4) country for Peppol Reporting
    }

    @PeppolMlsHandler
    void answer(ReceivedMls mls) {
        // mls.getReferencedInstanceIdentifier() = the envelope id of the document you sent
        markDelivered(mls.getReferencedInstanceIdentifier(), mls.isAccepted(), mls.getIssues());
    }
}
```

- A handler without `documentType` takes everything else. A document no handler takes is not taken over (`503`), so that it arrives
  again once the handler is deployed; `stheno.inbound.unhandled-documents=reject` rejects it instead (`RE`, reason `FD`).
- Return `rejected` for a technically unacceptable document; **throw** for "not now" (database down): nothing is decided, the document
  is retried.
- A handled document delivered again (Access Point retry or replay) does not reach your handler a second time.
- `doc.getDelivery().getVerificationResult()` tells what phoss-ap's own validation said, if it ran.

### What you may reject

An MLS rejection (`RE`) is only for technical faults. [MLS 1.1.0](https://docs.peppol.eu/edelivery/specs/mls/v1.1.0/mls/spec/)
section 2.2 has a closed list of reasons, among them schema violations (`SV`), fatal business rule violations and malformed or
mismatching content (`BV`), and a correct document that permanently cannot be passed on (`FD`). Warnings (`BW`) alone never reject, and
Stheno refuses such a rejection.

A **business objection** (unknown buyer, wrong price, no such order) is not an MLS rejection: accept the document and answer with an
[Invoice Response](#checks-and-building-blocks).

Only one MLS exists per document. If your rejection does not get through (phoss-ap already sent its fallback `AB`, MLS sending is
disabled there, the verdict is switched off, or every attempt failed), Stheno logs an error and publishes `RejectionNotDelivered`: the
sender may believe the document was delivered. (With inline sync forwarding and the verdict switched off, the rejection travels in the
forwarding answer instead.)

## Following what you sent

The delivery tracker answers "what happened to the invoice I sent?". It sends nothing: you tell it which documents went out, and the
MLS answers your Access Point forwards to the inbound endpoint do the rest (your Access Point has to forward them).

```properties
stheno.delivery.enabled=true
stheno.delivery.store=jdbc          # memory (default) forgets everything on restart
stheno.delivery.retention=90d       # how long a sent document is followed
stheno.delivery.overdue-after=24h
```

```java
// When you hand a document to your Access Point: the SBDH instance identifier of the envelope
tracker.track(envelope);                    // an envelope you built yourself
tracker.track(instanceIdentifier, false);   // or the identifier your Access Point gave you

@EventListener
void decided(SthenoEvents.DeliveryDecided event) {      // CONFIRMED, UNCONFIRMED or REJECTED
    invoices.update(event.getDocument().getInstanceIdentifier(), event.getStatus(), event.getDocument().getMls().getIssues());
}

// Or ask at any time
tracker.find(instanceIdentifier).map(tracker::statusOf);
```

| Status | Meaning |
|---|---|
| `NO_REJECTION` | No MLS, and only failures are reported: the normal case. Not a confirmation. |
| `AWAITING` | A positive MLS was requested and has not arrived yet |
| `OVERDUE` | Requested, but nothing after 24 hours: ask your Access Point |
| `CONFIRMED` | `AP`: delivered, confirmed by the receiver's system |
| `UNCONFIRMED` | `AB`: delivered towards the receiver, without confirmation |
| `REJECTED` | `RE`: not delivered, with the reasons |

- **Silence is normal.** Peppol reports only failures unless the document asks for a positive answer (`ALWAYS_SEND`). Pass `true` as
  the second argument of `track` only if it really goes out that way; whether an envelope you built keeps that setting depends on
  your Access Point.
- A document keeps its **first** MLS; later ones are ignored (`MlsIgnored`).
- An MLS that arrives before you registered its document is kept (`MlsForUnknownDocument`) and applied by `track`.
- `OVERDUE` (`DeliveryOverdue`) is never a reason to send the document again by itself.
- Events can come more than once: if your listener throws, the MLS is processed again. With background processing that happens
  `handler-retry-attempts` times, so treat `find` as the source of truth.

## What the buyer says: Invoice Responses

The MLS says whether your invoice arrived. A Peppol **Invoice Response** says what the buyer does with it: received, in process,
under query, conditionally accepted, rejected, accepted, paid. Buyers are not obliged to send one for you to get paid, so no response
means nothing.

```java
@PeppolInvoiceResponseHandler
InboundOutcome response(InvoiceResponse response) {         // optionally also (InvoiceResponse, InboundDocument)
    notes.add(response.getInvoiceNumber(), response.getStatus(), response.getStatusEntries());
    return InboundOutcome.accepted("BE");                   // also when the buyer rejected your invoice (RE)
}
```

A response is a business document like any other: your handler decides its MLS verdict, and `rejected` is only for technical faults.
A response that cannot be read counts as a handler failure. At most one such method; without it, responses go to a handler for their
document type or the one without `documentType`.

With [delivery tracking](#following-what-you-sent) on, Stheno also keeps the responses per invoice:

```java
tracker.track(envelope);                                    // an envelope you built: the invoice is read from it
tracker.track(instanceIdentifier, false, InvoiceReference.of(   // or say which invoice it is
        "0208:0123456749", "0088:5798000000001", "INV-0001", "380", issueDate));

@EventListener
void answered(SthenoEvents.InvoiceResponseTracked event) {
    invoices.buyerStatus(event.getDocument().getInstanceIdentifier(), event.getHistory().getStatus());
}

// Or ask at any time
tracker.find(instanceIdentifier).map(tracker::responsesTo).map(ResponseHistory::getStatus);
```

- A response belongs to your invoice if the **invoice number and type code** match, it comes **from the participant you sent the
  invoice to** and goes to the participant you sent it from, and the invoice dates do not differ (a response may leave the date out).
  A response from another participant, such as a service provider answering under its own identifier, stays unmatched
  (`InvoiceResponseForUnknownInvoice`).
- An invoice can get several responses. They advance in the order `AB`, `IP`, `UQ`, `CA`, `RE`, `AP`, `PD`, not all of which need to
  occur; `RE` and `PD` are final. A partial payment (`PD` with reason `PPD`) is not.
- A response that goes backwards or follows a final one (a rejection after "accepted", anything after "paid") does not change the
  status. It is kept and published as `InvoiceResponseOutOfSequence`: somebody should look at it.
- Responses are tracked after your handler accepted them, so **you need a handler** (any of the above) even if you only want the
  tracking. If tracking fails (e.g. database down), the response can be delivered again and your handler is called again.
- A response that arrives before you registered its invoice is kept and applied by `track`.
- The delivery status (MLS) and the invoice status (responses) are separate: neither changes the other.

## Databases

With `stheno.inbound.store=jdbc` and `stheno.delivery.store=jdbc` Stheno uses your primary `DataSource` bean and its pool. For another
database, define your own `ReceivedMessageStore` or `DeliveryStore` bean.

- **Stheno runs and commits its own transactions**, whatever the pool's auto-commit setting. It does not join yours: calling
  `tracker.track` in a `@Transactional` method takes a second connection, and a rollback does not undo it. Size the pool for that.
  Spring's `TransactionAwareDataSourceProxy` is bypassed. Another data source that hands out the connection of the current transaction
  (e.g. a container managed one) is not supported.
- `@Transactional` on a handler works as for any bean method (not `private`) and covers your own writes. Your transaction commits
  before Stheno records the document as handled, so a crash in between runs the handler again: make it idempotent, e.g. with a unique
  key on the instance identifier. Stheno's events are mostly published outside any transaction: use `@EventListener`, not
  `@TransactionalEventListener`.
- Missing tables are created at startup. With your own migrations (Flyway, Liquibase) set `stheno.inbound.jdbc-create-table=false` and
  `stheno.delivery.jdbc-create-table=false`; the table definitions are in the Javadoc of `JdbcReceivedMessageStore` and
  `JdbcDeliveryStore`.
- Times are stored as UTC. Expired records are deleted regularly (`stheno.inbound.duplicate-retention`, `stheno.delivery.retention`).
- Tested with H2, PostgreSQL 14 and MariaDB 10.11. MySQL, SQL Server and Oracle are not tested.

## When processing is interrupted

With background processing the Access Point gets its `200` before your handler runs, and the document is only held in memory. If the
application stops in between, Stheno cannot recover it by itself: **deliver it again at the Access Point** (replay).

- With `stheno.inbound.store=jdbc`, a document without a decision for longer than `stheno.inbound.processing-timeout` counts as lost:
  it is reported (log, `DocumentsUnfinished` event) and a new delivery is handled. Set the timeout longer than your slowest handler.
- The memory store forgets everything on restart: a replay is handled, but nothing reports what was lost (a normal shutdown logs it).
- If the Access Point must keep the responsibility until your handler is done, use `stheno.inbound.processing=inline` (keep the
  handler fast: it runs inside the Peppol exchange).

## Configuration and the matching phoss-ap settings

```properties
stheno.inbound.path=/peppol/inbound
stheno.inbound.forwarding-mode=async          # = phoss-ap forwarding.mode (async: http_post_async, sync: http_post_sync)
stheno.inbound.processing=background          # background (recommended) | inline
stheno.inbound.auth-header-name=Authorization
stheno.inbound.auth-header-value=Bearer change-me
stheno.inbound.store=memory                   # memory | jdbc
stheno.inbound.duplicate-retention=30d
stheno.inbound.processing-timeout=10m         # undecided for longer = lost
stheno.inbound.unhandled-documents=retry      # retry | reject

stheno.access-point.base-url=https://ap.example.com
stheno.access-point.token=change-me           # = phoss-ap phase4.api.requiredtoken
stheno.access-point.report-receiver-country=true
stheno.access-point.mls-verdict=true
```

phoss-ap side:

```properties
forwarding.mode=http_post_async
forwarding.http.endpoint=https://erp.example.com/peppol/inbound
forwarding.http.headers.1.name=Authorization
forwarding.http.headers.1.value=Bearer change-me
mls.sending.trigger=api      # the positive MLS waits for your verdict (keep auto and set stheno.access-point.mls-verdict=false otherwise)
```

Why the MLS verdict matters: Peppol only allows the positive MLS code `AP` after "a verifiable confirmation" from the receiver's
system (MLS 1.1.0). With `mls-verdict=true` Stheno gives exactly that confirmation, or the rejection with your reasons. If your
handler does not answer in time, phoss-ap's watchdog sends a fallback `AB` itself.

How Stheno answers the forwarding call:

| Situation | async forwarding | sync forwarding |
|---|---|---|
| received, handled in background | `200` | `200 {"status":"received"}` (country reported later) |
| inline, accepted | `200` | `200 {"countryCodeC4":"DK"}` |
| inline, rejected, MLS verdict on | `200` + `RE` via API | `200` + `RE` via API |
| inline, rejected, MLS verdict off | `200` | `200 {"retry":"none"}` (phoss-ap sends `RE` itself) |
| inline, handler threw | `503` (phoss-ap retries) | `503` |
| no handler for the document type | `503` | `503` |
| duplicate of a handled document | `200` | `200` (same country as the first time) |
| duplicate of a document not decided yet | `503` | `503` |
| broken envelope | `400` | `200 {"retry":"none"}` |
| wrong auth header / too large | `401` / `413` | `401` / `413` |

The endpoint is a normal Spring MVC endpoint: your Spring Security rules apply. Exclude it from CSRF protection (the Access Point is
a machine client) and protect it with the header above or your own rules. Use HTTPS.

## Events, metrics, health

- Spring events (`SthenoEvents`): `DocumentReceived`, `DuplicateReceived`, `DocumentHandled`, `HandlerFailed`, `MlsReceived`,
  `AccessPointAcknowledged`, `RejectionNotDelivered`, `DocumentsUnfinished`; with delivery tracking `DeliveryDecided`,
  `DeliveryOverdue`, `MlsForUnknownDocument`, `MlsIgnored`, `InvoiceResponseTracked`, `InvoiceResponseOutOfSequence`,
  `InvoiceResponseForUnknownInvoice`.
- Micrometer: `stheno.inbound.received`, `stheno.inbound.duplicates`, `stheno.inbound.handled{outcome}`,
  `stheno.inbound.handler.failures`, `stheno.ap.acknowledgements{result}`, `stheno.ap.rejections.undelivered`,
  `stheno.delivery.decided{status}`, `stheno.delivery.overdue`, `stheno.delivery.mls.unknown`, `stheno.delivery.mls.ignored`,
  `stheno.delivery.responses{status}`, `stheno.delivery.responses.out-of-sequence`, `stheno.delivery.responses.unknown`.
- Actuator health `stheno`: handlers, pending documents, switches, `consecutiveAcknowledgementFailures`.
- Handlers run on virtual threads; define an `Executor` bean named `sthenoInboundExecutor` to use your own.

## Checks and building blocks

```java
// Identifiers (peppol-commons rules, code list states, check digits)
IdCheck check = PeppolIds.checkParticipantId("0208:0123456749", IdUsage.NEW);
@PeppolParticipantId String peppolId;                     // Bean Validation on your own DTO fields

// Lookup (stheno.lookup.enabled=true): "can this customer receive invoices on Peppol?"
ReceiverCapability c = lookup.lookup("0088:5798000000001", invoiceDocType, billingProcess);
c.canReceive();

// Validation (stheno.validation.enabled=true, stheno.validation.warm-up=eu.peppol.bis3:invoice:latest-active)
ValidationReport report = validator.validate(doc);
report.isValid();                                         // warnings never make a document invalid

// Answer an invoice you received: an Invoice Response (T111) in an envelope, to hand to your Access Point
BuiltEnvelope reply = InvoiceResponseBuilder.replyTo(doc)      // participants, names, invoice number, type and date
        .id("imr-1")
        .status(InvoiceResponseBuilder.Status.RE)
        .reason(InvoiceResponseBuilder.Reason.REF, "Order reference not found")
        .buildEnvelope("DK");                                  // your country

// Without the invoice document, give everything yourself
InvoiceResponseBuilder.create()
        .sender("0088:5798000000001", "Buyer A/S").receiver("0208:0123456749", "Seller NV")
        .invoice("INV-0001", "380", null);

// Read one outside the inbound flow
InvoiceResponse response = new InvoiceResponseReader().read(element);
```

`replyTo` takes a UBL invoice or credit note and only copies what it says: what is missing is reported by `build`. For self-billed
documents set the names with `sender` and `receiver`. Check the result with the validator before you send it.

`EnvelopeBuilder` wraps any document (XML, binary or text) in a Peppol envelope; the sender country is required, never defaulted.

## Testing

```java
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InboxTest {

    static final FakeAccessPoint AP = FakeAccessPoint.start();

    @DynamicPropertySource
    static void stheno(DynamicPropertyRegistry registry) {
        AP.springProperties().forEach((k, v) -> registry.add(k, () -> v));
    }

    @LocalServerPort int port;

    @Test
    void acceptsInvoices() {
        AP.forwardTo(URI.create("http://localhost:" + port + "/peppol/inbound"));
        Delivery d = AP.deliver(FakeAccessPoint.sampleInvoiceEnvelope());
        assertThat(AP.awaitMlsVerdict(d.getInstanceIdentifier(), Duration.ofSeconds(5)).isAccepted()).isTrue();
        assertThat(AP.awaitCountryReport(d.getInstanceIdentifier(), Duration.ofSeconds(5)).getReceiverCountry()).isEqualTo("DK");
    }
}
```

The fake can also deliver the same envelope twice, broken envelopes, MLS answers (`deliverMls`), phoss-ap verification headers, and
answer the acknowledgement calls with any status (`respondToMlsVerdictWith(500)`).

## Not in scope

Sending documents, AS4, being an Access Point, signing, format conversion, commercial Access Point APIs (they can be plugged in by
implementing the inbound side yourself: `InboundProcessor` works with any transport).

## Building

JDK 21 and Maven 3.9+: `mvn install`. Live network test (Peppol test SML, read-only): `mvn test -DargLine="-Dstheno.live=true"`.
