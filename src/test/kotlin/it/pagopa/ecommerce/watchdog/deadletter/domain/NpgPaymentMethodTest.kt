package it.pagopa.ecommerce.watchdog.deadletter.domain

import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.NullSource
import org.junit.jupiter.params.provider.ValueSource

class NpgPaymentMethodTest {

    @ParameterizedTest
    @CsvSource(
        "CP, CARDS",
        "PPAL, PAYPAL",
        "MYBK, MYBANK",
        "GOOG, GOOGLEPAY",
        "APPL, APPLEPAY",
        "BPAY, BANCOMATPAY",
        "SATY, SATISPAY_DIRECT",
    )
    fun `should resolve the NPG service name from the payment type code`(
        typeCode: String,
        serviceName: String,
    ) {
        assertEquals(serviceName, NpgPaymentMethod.fromTypeCode(typeCode)?.serviceName)
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = ["", "UNKNOWN"])
    fun `should return null for a missing or unknown payment type code`(typeCode: String?) {
        assertNull(NpgPaymentMethod.fromTypeCode(typeCode))
    }
}
