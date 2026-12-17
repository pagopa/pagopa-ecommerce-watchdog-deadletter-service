package it.pagopa.ecommerce.watchdog.deadletter.exception

import org.springframework.http.HttpStatus

class InvalidDateRangeException(detail: String) : ApiError(detail) {
    override fun toRestException(): RestApiException =
        RestApiException(HttpStatus.BAD_REQUEST, "Invalid date range", message!!)
}
