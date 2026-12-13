package io.github.b077as.stheno.test;

import com.helger.phive.peppol.PeppolValidation;
import io.github.b077as.stheno.validation.DocumentValidator;
import io.github.b077as.stheno.validation.ValidationReport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/** The sample invoice shipped for tests must pass the official Peppol BIS 3 rules, today and after the next release. */
class SampleInvoiceTest {

    @Test
    void sampleInvoiceIsValidPeppolBis3() {
        DocumentValidator validator = new DocumentValidator();
        ValidationReport report = validator.validate(FakeAccessPoint.sampleInvoice());
        assertThat(report.getRuleSet()).startsWith("eu.peppol.bis3:invoice:");
        assertThat(report.getErrors()).as(report.getFindings().toString()).isEmpty();
    }

    /** BIS release 2026.11 (Billing 3.1.0) is mandatory from 2027-02-22: it is used from then on, not before. */
    @ParameterizedTest
    @CsvSource({
            "2026-12-14T12:00:00Z, eu.peppol.bis3:invoice:2026.5",
            "2027-02-21T12:00:00Z, eu.peppol.bis3:invoice:2026.5",
            "2027-02-23T12:00:00Z, eu.peppol.bis3:invoice:2026.11"
    })
    void ruleSetInForceIsUsedAndTheSampleInvoicePassesIt(String now, String expectedRuleSet) {
        DocumentValidator validator = new DocumentValidator(PeppolValidation::initStandard,
                Clock.fixed(Instant.parse(now), ZoneOffset.UTC));
        ValidationReport report = validator.validate(FakeAccessPoint.sampleInvoice());
        assertThat(report.getRuleSet()).isEqualTo(expectedRuleSet);
        assertThat(report.getErrors()).as(report.getFindings().toString()).isEmpty();
    }
}
