package it.pagopa.ecommerce.watchdog.deadletter.domain

/**
 * NPG payment methods accepted by helpdesk-commands for a forced refund, keyed by the AFM payment
 * type code returned by the helpdesk-service (e.g. SATY for Satispay).
 */
enum class NpgPaymentMethod(val typeCode: String, val serviceName: String) {
    CARDS("CP", "CARDS"),
    PAYPAL("PPAL", "PAYPAL"),
    MYBANK("MYBK", "MYBANK"),
    GOOGLEPAY("GOOG", "GOOGLEPAY"),
    APPLEPAY("APPL", "APPLEPAY"),
    BANCOMATPAY("BPAY", "BANCOMATPAY"),
    SATISPAY("SATY", "SATISPAY_DIRECT");

    companion object {
        /**
         * Returns the NPG payment method for the given type code, or null if missing or unknown.
         */
        fun fromTypeCode(typeCode: String?): NpgPaymentMethod? =
            entries.firstOrNull { it.typeCode == typeCode }
    }
}
