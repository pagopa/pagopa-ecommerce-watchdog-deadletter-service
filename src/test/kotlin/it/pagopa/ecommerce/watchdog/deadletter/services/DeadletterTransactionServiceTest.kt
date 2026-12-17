package it.pagopa.ecommerce.watchdog.deadletter.services

import it.pagopa.ecommerce.watchdog.deadletter.clients.EcommerceHelpdeskServiceClient
import it.pagopa.ecommerce.watchdog.deadletter.clients.NodoTechnicalSupportClient
import it.pagopa.ecommerce.watchdog.deadletter.config.ActionTypeConfig
import it.pagopa.ecommerce.watchdog.deadletter.documents.Action
import it.pagopa.ecommerce.watchdog.deadletter.documents.ActionType
import it.pagopa.ecommerce.watchdog.deadletter.documents.CalendarStats
import it.pagopa.ecommerce.watchdog.deadletter.documents.Note
import it.pagopa.ecommerce.watchdog.deadletter.exception.InvalidActionValue
import it.pagopa.ecommerce.watchdog.deadletter.exception.InvalidDateRangeException
import it.pagopa.ecommerce.watchdog.deadletter.exception.InvalidNoteId
import it.pagopa.ecommerce.watchdog.deadletter.exception.InvalidTransactionId
import it.pagopa.ecommerce.watchdog.deadletter.exception.NotesLimitException
import it.pagopa.ecommerce.watchdog.deadletter.repositories.CalendarStatsRepository
import it.pagopa.ecommerce.watchdog.deadletter.repositories.DeadletterTransactionActionRepository
import it.pagopa.ecommerce.watchdog.deadletter.repositories.DeadletterTransactionNoteRepository
import it.pagopa.generated.ecommerce.helpdesk.model.DeadLetterEventDto
import it.pagopa.generated.ecommerce.helpdesk.model.DeadLetterTransactionInfoDto
import it.pagopa.generated.ecommerce.helpdesk.model.PageInfoDto
import it.pagopa.generated.ecommerce.helpdesk.model.PaymentDetailInfoDto
import it.pagopa.generated.ecommerce.helpdesk.model.PaymentInfoDto
import it.pagopa.generated.ecommerce.helpdesk.model.SearchDeadLetterEventResponseDto
import it.pagopa.generated.ecommerce.helpdesk.model.SearchNpgOperationsResponseDto
import it.pagopa.generated.ecommerce.helpdesk.model.SearchTransactionResponseDto
import it.pagopa.generated.ecommerce.helpdesk.model.TransactionInfoDto
import it.pagopa.generated.ecommerce.helpdesk.model.TransactionResultDto
import it.pagopa.generated.ecommerce.helpdesk.model.TransactionStatusDto
import it.pagopa.generated.ecommerce.helpdesk.model.UserInfoDto
import it.pagopa.generated.ecommerce.watchdog.deadletter.v1.model.ActionTypeDto as DtoV1
import it.pagopa.generated.ecommerce.watchdog.deadletter.v1.model.DeadletterTransactionsActionInputDto
import it.pagopa.generated.ecommerce.watchdog.deadletter.v1.model.ListDeadletterTransactions200ResponseDto
import it.pagopa.generated.ecommerce.watchdog.deadletter.v2.model.ActionTypeDto as DtoV2
import it.pagopa.generated.ecommerce.watchdog.deadletter.v2.model.DeadletterTransactionActionDto
import it.pagopa.generated.ecommerce.watchdog.deadletter.v2.model.DeadletterTransactionActionsRequestDto
import it.pagopa.generated.ecommerce.watchdog.deadletter.v2.model.DeadletterTransactionDto
import it.pagopa.generated.ecommerce.watchdog.deadletter.v2.model.ListDeadletterTransactions200ResponseDto as ListDeadletterTransactions200ResponseDtoV2
import it.pagopa.generated.nodo.support.model.PositionPaymentSnapshotDtoDto
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Optional
import java.util.UUID
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.kotlin.*
import org.mockito.kotlin.argumentCaptor
import org.springframework.http.HttpHeaders
import org.springframework.web.reactive.function.client.WebClientResponseException
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import reactor.test.StepVerifier

class DeadletterTransactionServiceTest {

    private val noteNumLimit: Long = 10
    private val noteUpdateLimitTime: Long = 60
    private val noteDeleteLimitTime: Long = 60

    private val ecommerceHelpdeskServiceV1: EcommerceHelpdeskServiceClient = mock()
    private val nodoTechnicalSupportClient: NodoTechnicalSupportClient = mock()
    private val deadletterTransactionActionRepository: DeadletterTransactionActionRepository =
        mock()
    private val actionConfig: ActionTypeConfig = ActionTypeConfig()
    private val deadletterTransactionsNoteRepo: DeadletterTransactionNoteRepository = mock()
    private val calendarStatsRepository: CalendarStatsRepository = mock()
    private val deadletterTransactionsService: DeadletterTransactionsService =
        DeadletterTransactionsService(
            ecommerceHelpdeskServiceV1,
            nodoTechnicalSupportClient,
            deadletterTransactionActionRepository,
            deadletterTransactionsNoteRepo,
            calendarStatsRepository,
            actionConfig,
            noteNumLimit,
            noteUpdateLimitTime,
            noteDeleteLimitTime,
        )

    @Test
    fun `getDeadletterTransactions should return a ListDeadletterTransactions200ResponseDto with an element`() {
        val date: LocalDate = LocalDate.parse("2025-08-19")
        val pageNumber = 0
        val pageSize = 1

        val transactionInfo = DeadLetterTransactionInfoDto()
        transactionInfo.transactionId = "testTransactionId"
        transactionInfo.paymentGateway = "NPG"

        val deadletterEventDto = DeadLetterEventDto()
        deadletterEventDto.data = "2025-08-19"
        deadletterEventDto.transactionInfo = transactionInfo

        val deadletterEvents: ArrayList<DeadLetterEventDto> = ArrayList<DeadLetterEventDto>()
        deadletterEvents.add(deadletterEventDto)

        val searchDeadLetterEventResponseDto = SearchDeadLetterEventResponseDto()
        searchDeadLetterEventResponseDto.deadLetterEvents = deadletterEvents
        val pageInfoDto = PageInfoDto()
        pageInfoDto.current = 0
        pageInfoDto.total = 0
        searchDeadLetterEventResponseDto.page = pageInfoDto

        val transactionResultDto = TransactionResultDto()
        val paymentInfoDto = PaymentInfoDto()
        paymentInfoDto.origin = "CHECKOUT"
        val paymentDetailInfoDto = PaymentDetailInfoDto()
        paymentDetailInfoDto.rptId = "00000000000000"
        val details = ArrayList<PaymentDetailInfoDto>()
        details.add(paymentDetailInfoDto)
        paymentInfoDto.details = details
        val transactionInfoDto = TransactionInfoDto()
        transactionInfoDto.creationDate = OffsetDateTime.MIN

        transactionResultDto.transactionInfo = transactionInfoDto
        transactionResultDto.paymentInfo = paymentInfoDto

        val searchTransactionResponseDto = SearchTransactionResponseDto()
        searchTransactionResponseDto.transactions.add(transactionResultDto)

        whenever(ecommerceHelpdeskServiceV1.getDeadletterTransactionsByFilter(any(), any(), any()))
            .thenReturn(Mono.just(searchDeadLetterEventResponseDto))

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any()))
            .thenReturn(Mono.just(searchTransactionResponseDto))

        whenever(ecommerceHelpdeskServiceV1.searchNpgOperations(any()))
            .thenReturn(Mono.just(SearchNpgOperationsResponseDto()))

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactions(date, pageNumber, pageSize)
            )
            .expectNextMatches { response ->
                response.javaClass == ListDeadletterTransactions200ResponseDto::class.java &&
                    response.deadletterTransactions.isNotEmpty() &&
                    response.deadletterTransactions[0].transactionId == "testTransactionId" &&
                    response.page.current == 0 &&
                    response.page.total == 0
            }
            .verifyComplete()

        verify(ecommerceHelpdeskServiceV1)
            .getDeadletterTransactionsByFilter(date, pageSize, pageNumber)
        verify(ecommerceHelpdeskServiceV1).searchTransactions("testTransactionId")
        verify(ecommerceHelpdeskServiceV1).searchNpgOperations("testTransactionId")
    }

    @Test
    fun `getDeadletterTransactions should return a ListDeadletterTransactions200ResponseDto with an empty deadletterTransaction`() {
        val date: LocalDate = LocalDate.parse("2025-08-19")
        val pageNumber = 0
        val pageSize = 1

        whenever(ecommerceHelpdeskServiceV1.getDeadletterTransactionsByFilter(any(), any(), any()))
            .thenReturn(Mono.empty<SearchDeadLetterEventResponseDto>())

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactions(date, pageNumber, pageSize)
            )
            .expectNextMatches { response ->
                response.javaClass == ListDeadletterTransactions200ResponseDto::class.java &&
                    response.deadletterTransactions.isEmpty() &&
                    response.page.current == 0 &&
                    response.page.total == 0 &&
                    response.page.results == 0
            }
            .verifyComplete()
        verify(ecommerceHelpdeskServiceV1)
            .getDeadletterTransactionsByFilter(date, pageSize, pageNumber)
    }

    @Test
    fun `getDeadletterTransactions should return an empty ListDeadletterTransactions200ResponseDto because of the getDeadletterTransactionsByFilter error`() {
        val date: LocalDate = LocalDate.parse("2025-08-19")
        val pageNumber: Int = 0
        val pageSize: Int = 1

        val transactionInfo: DeadLetterTransactionInfoDto = DeadLetterTransactionInfoDto()
        transactionInfo.transactionId = "testTransactionId"

        val deadletterEventDto: DeadLetterEventDto = DeadLetterEventDto()
        deadletterEventDto.data = "2025-08-19"
        deadletterEventDto.transactionInfo = transactionInfo

        val deadletterEvents: ArrayList<DeadLetterEventDto> = ArrayList<DeadLetterEventDto>()
        deadletterEvents.add(deadletterEventDto)

        val searchDeadLetterEventResponseDto: SearchDeadLetterEventResponseDto =
            SearchDeadLetterEventResponseDto()
        searchDeadLetterEventResponseDto.deadLetterEvents = deadletterEvents
        val pageInfoDto: PageInfoDto = PageInfoDto()
        pageInfoDto.current = 0
        pageInfoDto.total = 0
        searchDeadLetterEventResponseDto.page = pageInfoDto

        val transactionResultDto: TransactionResultDto = TransactionResultDto()
        val paymentInfoDto: PaymentInfoDto = PaymentInfoDto()
        paymentInfoDto.origin = "CHECKOUT"
        val paymentDetailInfoDto: PaymentDetailInfoDto = PaymentDetailInfoDto()
        paymentDetailInfoDto.rptId = "00000000000000"
        val details = ArrayList<PaymentDetailInfoDto>()
        details.add(paymentDetailInfoDto)
        paymentInfoDto.details = details
        val transactionInfoDto: TransactionInfoDto = TransactionInfoDto()
        transactionInfoDto.creationDate = OffsetDateTime.MIN

        transactionResultDto.transactionInfo = transactionInfoDto
        transactionResultDto.paymentInfo = paymentInfoDto

        val searchTransactionResponseDto: SearchTransactionResponseDto =
            SearchTransactionResponseDto()
        searchTransactionResponseDto.transactions.add(transactionResultDto)

        val expectedError: Exception = Exception("Error during the fetch")

        whenever(ecommerceHelpdeskServiceV1.getDeadletterTransactionsByFilter(any(), any(), any()))
            .thenReturn(Mono.error(expectedError))

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any()))
            .thenReturn(Mono.just(searchTransactionResponseDto))

        whenever(ecommerceHelpdeskServiceV1.searchNpgOperations(any()))
            .thenReturn(Mono.just(SearchNpgOperationsResponseDto()))

        whenever(nodoTechnicalSupportClient.paymentTokenPaymentTokenGet(any()))
            .thenReturn(Mono.just(PositionPaymentSnapshotDtoDto()))

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactions(date, pageNumber, pageSize)
            )
            .expectNextMatches { response ->
                response.javaClass == ListDeadletterTransactions200ResponseDto::class.java &&
                    response.deadletterTransactions.isEmpty() &&
                    // response.deadletterTransactions[0].geteCommerceDetails() == null &&
                    // response.deadletterTransactions[0].nodoDetails == null &&
                    // response.deadletterTransactions[0].geteCommerceStatus() == null &&
                    // response.deadletterTransactions[0].gatewayAuthorizationStatus == null &&
                    // response.deadletterTransactions[0].npgDetails == null &&
                    response.page.current == 0 &&
                    response.page.total == 0
            }
            .verifyComplete()
    }

    @Test
    fun `getDeadletterTransactions should return an empty ListDeadletterTransactions200ResponseDto because of the searchTransactions error`() {
        val date: LocalDate = LocalDate.parse("2025-08-19")
        val pageNumber: Int = 0
        val pageSize: Int = 1

        val transactionInfo: DeadLetterTransactionInfoDto = DeadLetterTransactionInfoDto()
        transactionInfo.transactionId = "testTransactionId"

        val deadletterEventDto: DeadLetterEventDto = DeadLetterEventDto()
        deadletterEventDto.data = "2025-08-19"
        deadletterEventDto.transactionInfo = transactionInfo

        val deadletterEvents: ArrayList<DeadLetterEventDto> = ArrayList<DeadLetterEventDto>()
        deadletterEvents.add(deadletterEventDto)

        val searchDeadLetterEventResponseDto: SearchDeadLetterEventResponseDto =
            SearchDeadLetterEventResponseDto()
        searchDeadLetterEventResponseDto.deadLetterEvents = deadletterEvents
        val pageInfoDto: PageInfoDto = PageInfoDto()
        pageInfoDto.current = 0
        pageInfoDto.total = 0
        searchDeadLetterEventResponseDto.page = pageInfoDto

        val transactionResultDto: TransactionResultDto = TransactionResultDto()
        val paymentInfoDto: PaymentInfoDto = PaymentInfoDto()
        paymentInfoDto.origin = "CHECKOUT"
        val paymentDetailInfoDto: PaymentDetailInfoDto = PaymentDetailInfoDto()
        paymentDetailInfoDto.rptId = "00000000000000"
        val details = ArrayList<PaymentDetailInfoDto>()
        details.add(paymentDetailInfoDto)
        paymentInfoDto.details = details
        val transactionInfoDto: TransactionInfoDto = TransactionInfoDto()
        transactionInfoDto.creationDate = OffsetDateTime.MIN

        transactionResultDto.transactionInfo = transactionInfoDto
        transactionResultDto.paymentInfo = paymentInfoDto

        val searchTransactionResponseDto: SearchTransactionResponseDto =
            SearchTransactionResponseDto()
        searchTransactionResponseDto.transactions.add(transactionResultDto)

        val expectedError: Exception = Exception("Error during the fetch")

        whenever(ecommerceHelpdeskServiceV1.getDeadletterTransactionsByFilter(any(), any(), any()))
            .thenReturn(Mono.just(searchDeadLetterEventResponseDto))

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any()))
            .thenReturn(Mono.error(expectedError))

        whenever(ecommerceHelpdeskServiceV1.searchNpgOperations(any()))
            .thenReturn(Mono.just(SearchNpgOperationsResponseDto()))

        whenever(nodoTechnicalSupportClient.paymentTokenPaymentTokenGet(any()))
            .thenReturn(Mono.just(PositionPaymentSnapshotDtoDto()))

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactions(date, pageNumber, pageSize)
            )
            .expectNextMatches { response ->
                response.javaClass == ListDeadletterTransactions200ResponseDto::class.java &&
                    response.deadletterTransactions.isEmpty() &&
                    // response.deadletterTransactions[0].getNodoDetails() == null &&
                    // response.deadletterTransactions[0].geteCommerceDetails() == null &&
                    // response.deadletterTransactions[0].transactionId == "testTransactionId" &&
                    response.page.current == 0 &&
                    response.page.total == 0
            }
            .verifyComplete()
    }

    @Test
    fun `getDeadletterTransactions should return an empty ListDeadletterTransactions200ResponseDto because of the searchNpgOperations error`() {
        val date: LocalDate = LocalDate.parse("2025-08-19")
        val pageNumber: Int = 0
        val pageSize: Int = 1

        val transactionInfo: DeadLetterTransactionInfoDto = DeadLetterTransactionInfoDto()
        transactionInfo.transactionId = "testTransactionId"

        val deadletterEventDto: DeadLetterEventDto = DeadLetterEventDto()
        deadletterEventDto.data = "2025-08-19"
        deadletterEventDto.transactionInfo = transactionInfo

        val deadletterEvents: ArrayList<DeadLetterEventDto> = ArrayList<DeadLetterEventDto>()
        deadletterEvents.add(deadletterEventDto)

        val searchDeadLetterEventResponseDto: SearchDeadLetterEventResponseDto =
            SearchDeadLetterEventResponseDto()
        searchDeadLetterEventResponseDto.deadLetterEvents = deadletterEvents
        val pageInfoDto: PageInfoDto = PageInfoDto()
        pageInfoDto.current = 0
        pageInfoDto.total = 0
        searchDeadLetterEventResponseDto.page = pageInfoDto

        val transactionResultDto: TransactionResultDto = TransactionResultDto()
        val paymentInfoDto: PaymentInfoDto = PaymentInfoDto()
        paymentInfoDto.origin = "CHECKOUT"
        val paymentDetailInfoDto: PaymentDetailInfoDto = PaymentDetailInfoDto()
        paymentDetailInfoDto.rptId = "00000000000000"
        val details = ArrayList<PaymentDetailInfoDto>()
        details.add(paymentDetailInfoDto)
        paymentInfoDto.details = details
        val transactionInfoDto: TransactionInfoDto = TransactionInfoDto()
        transactionInfoDto.creationDate = OffsetDateTime.MIN

        transactionResultDto.transactionInfo = transactionInfoDto
        transactionResultDto.paymentInfo = paymentInfoDto

        val searchTransactionResponseDto: SearchTransactionResponseDto =
            SearchTransactionResponseDto()
        searchTransactionResponseDto.transactions.add(transactionResultDto)

        val expectedError: Exception = Exception("Error during the fetch")

        whenever(ecommerceHelpdeskServiceV1.getDeadletterTransactionsByFilter(any(), any(), any()))
            .thenReturn(Mono.just(searchDeadLetterEventResponseDto))

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any()))
            .thenReturn(Mono.just(searchTransactionResponseDto))

        whenever(ecommerceHelpdeskServiceV1.searchNpgOperations(any()))
            .thenReturn(Mono.error(expectedError))

        whenever(nodoTechnicalSupportClient.paymentTokenPaymentTokenGet(any()))
            .thenReturn(Mono.just(PositionPaymentSnapshotDtoDto()))

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactions(date, pageNumber, pageSize)
            )
            .expectNextMatches { response ->
                response.javaClass == ListDeadletterTransactions200ResponseDto::class.java &&
                    response.deadletterTransactions.isEmpty() &&
                    response.page.current == 0 &&
                    response.page.total == 0
            }
            .verifyComplete()

        verify(ecommerceHelpdeskServiceV1)
            .getDeadletterTransactionsByFilter(date, pageSize, pageNumber)
        verify(ecommerceHelpdeskServiceV1).searchTransactions("testTransactionId")
    }

    @Test
    fun `getDeadletterTransactions should return a ListDeadletterTransactions200ResponseDto with deadletterTransactions empty because of rptId null`() {
        val date: LocalDate = LocalDate.parse("2025-08-19")
        val pageNumber: Int = 0
        val pageSize: Int = 1

        val transactionInfo: DeadLetterTransactionInfoDto = DeadLetterTransactionInfoDto()
        transactionInfo.transactionId = "testTransactionId"
        transactionInfo.paymentGateway = "NPG"

        val deadletterEventDto: DeadLetterEventDto = DeadLetterEventDto()
        deadletterEventDto.data = "2025-08-19"
        deadletterEventDto.transactionInfo = transactionInfo

        val deadletterEvents: ArrayList<DeadLetterEventDto> = ArrayList<DeadLetterEventDto>()
        deadletterEvents.add(deadletterEventDto)

        val searchDeadLetterEventResponseDto: SearchDeadLetterEventResponseDto =
            SearchDeadLetterEventResponseDto()
        searchDeadLetterEventResponseDto.deadLetterEvents = deadletterEvents
        val pageInfoDto: PageInfoDto = PageInfoDto()
        pageInfoDto.current = 0
        pageInfoDto.total = 0
        searchDeadLetterEventResponseDto.page = pageInfoDto

        val transactionResultDto: TransactionResultDto = TransactionResultDto()
        val paymentInfoDto: PaymentInfoDto = PaymentInfoDto()
        paymentInfoDto.origin = "CHECKOUT"
        val paymentDetailInfoDto: PaymentDetailInfoDto = PaymentDetailInfoDto()
        paymentDetailInfoDto.rptId = null
        val details = ArrayList<PaymentDetailInfoDto>()
        details.add(paymentDetailInfoDto)
        paymentInfoDto.details = details
        val transactionInfoDto: TransactionInfoDto = TransactionInfoDto()
        transactionInfoDto.creationDate = OffsetDateTime.MIN

        transactionResultDto.transactionInfo = transactionInfoDto
        transactionResultDto.paymentInfo = paymentInfoDto

        val searchTransactionResponseDto: SearchTransactionResponseDto =
            SearchTransactionResponseDto()
        searchTransactionResponseDto.transactions.add(transactionResultDto)

        val expectedError: Exception = Exception("Error during the fetch")

        whenever(ecommerceHelpdeskServiceV1.getDeadletterTransactionsByFilter(any(), any(), any()))
            .thenReturn(Mono.just(searchDeadLetterEventResponseDto))

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any()))
            .thenReturn(Mono.just(searchTransactionResponseDto))

        whenever(ecommerceHelpdeskServiceV1.searchNpgOperations(any()))
            .thenReturn(Mono.just(SearchNpgOperationsResponseDto()))

        whenever(nodoTechnicalSupportClient.paymentTokenPaymentTokenGet(any()))
            .thenReturn(Mono.just(PositionPaymentSnapshotDtoDto()))

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactions(date, pageNumber, pageSize)
            )
            .expectNextMatches { response ->
                response.javaClass == ListDeadletterTransactions200ResponseDto::class.java &&
                    response.deadletterTransactions.isNotEmpty() &&
                    // response.deadletterTransactions[0].geteCommerceDetails() == null &&
                    // response.deadletterTransactions[0].nodoDetails == null &&
                    // response.deadletterTransactions[0].geteCommerceStatus() == null &&
                    // response.deadletterTransactions[0].gatewayAuthorizationStatus == null &&
                    // response.deadletterTransactions[0].npgDetails == null &&
                    response.page.current == 0 &&
                    response.page.total == 0
            }
            .verifyComplete()

        verify(ecommerceHelpdeskServiceV1)
            .getDeadletterTransactionsByFilter(date, pageSize, pageNumber)
        verify(ecommerceHelpdeskServiceV1).searchTransactions("testTransactionId")
        verify(ecommerceHelpdeskServiceV1).searchNpgOperations("testTransactionId")
    }

    @Test
    fun `getDeadletterTransactions should return a ListDeadletterTransactions200ResponseDto with deadletterTransactions empty because of the searchNodoGivenNoticeNumberAndFiscalCode error`() {
        val date: LocalDate = LocalDate.parse("2025-08-19")
        val pageNumber: Int = 0
        val pageSize: Int = 1

        val transactionInfo: DeadLetterTransactionInfoDto = DeadLetterTransactionInfoDto()
        transactionInfo.transactionId = "testTransactionId"
        transactionInfo.paymentGateway = "NPG"

        val deadletterEventDto: DeadLetterEventDto = DeadLetterEventDto()
        deadletterEventDto.data = "2025-08-19"
        deadletterEventDto.transactionInfo = transactionInfo

        val deadletterEvents: ArrayList<DeadLetterEventDto> = ArrayList<DeadLetterEventDto>()
        deadletterEvents.add(deadletterEventDto)

        val searchDeadLetterEventResponseDto: SearchDeadLetterEventResponseDto =
            SearchDeadLetterEventResponseDto()
        searchDeadLetterEventResponseDto.deadLetterEvents = deadletterEvents
        val pageInfoDto: PageInfoDto = PageInfoDto()
        pageInfoDto.current = 0
        pageInfoDto.total = 0
        searchDeadLetterEventResponseDto.page = pageInfoDto

        val transactionResultDto: TransactionResultDto = TransactionResultDto()
        val paymentInfoDto: PaymentInfoDto = PaymentInfoDto()
        paymentInfoDto.origin = "CHECKOUT"
        val paymentDetailInfoDto: PaymentDetailInfoDto = PaymentDetailInfoDto()
        paymentDetailInfoDto.rptId = "00000000000000"
        val details = ArrayList<PaymentDetailInfoDto>()
        details.add(paymentDetailInfoDto)
        paymentInfoDto.details = details
        val transactionInfoDto: TransactionInfoDto = TransactionInfoDto()
        transactionInfoDto.creationDate = OffsetDateTime.MIN

        transactionResultDto.transactionInfo = transactionInfoDto
        transactionResultDto.paymentInfo = paymentInfoDto

        val searchTransactionResponseDto: SearchTransactionResponseDto =
            SearchTransactionResponseDto()
        searchTransactionResponseDto.transactions.add(transactionResultDto)

        val expectedError: Exception = Exception("Error during the fetch")

        whenever(ecommerceHelpdeskServiceV1.getDeadletterTransactionsByFilter(any(), any(), any()))
            .thenReturn(Mono.just(searchDeadLetterEventResponseDto))

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any()))
            .thenReturn(Mono.just(searchTransactionResponseDto))

        whenever(ecommerceHelpdeskServiceV1.searchNpgOperations(any()))
            .thenReturn(Mono.just(SearchNpgOperationsResponseDto()))

        whenever(nodoTechnicalSupportClient.paymentTokenPaymentTokenGet(any()))
            .thenReturn(Mono.error(expectedError))

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactions(date, pageNumber, pageSize)
            )
            .expectNextMatches { response ->
                response.javaClass == ListDeadletterTransactions200ResponseDto::class.java &&
                    response.deadletterTransactions.isNotEmpty() &&
                    response.deadletterTransactions[0].nodoDetails == null &&
                    // response.deadletterTransactions[0].geteCommerceDetails() != null &&
                    // response.deadletterTransactions[0].npgDetails != null &&
                    response.page.current == 0 &&
                    response.page.total == 0
            }
            .verifyComplete()

        verify(ecommerceHelpdeskServiceV1)
            .getDeadletterTransactionsByFilter(date, pageSize, pageNumber)
        verify(ecommerceHelpdeskServiceV1).searchTransactions("testTransactionId")
        verify(ecommerceHelpdeskServiceV1).searchNpgOperations("testTransactionId")
    }

    @Test
    fun `getDeadletterTransactions should return a ListDeadletterTransactions200ResponseDto with deadletterTransactions empty because transactionId in deadLetterEvent is null`() {
        val date: LocalDate = LocalDate.parse("2025-08-19")
        val pageNumber: Int = 0
        val pageSize: Int = 1

        val transactionInfo: DeadLetterTransactionInfoDto = DeadLetterTransactionInfoDto()
        transactionInfo.transactionId = "testTransactionId"

        val deadletterEventDto: DeadLetterEventDto = DeadLetterEventDto()
        deadletterEventDto.data = "2025-08-19"
        deadletterEventDto.transactionInfo = null

        val deadletterEvents: ArrayList<DeadLetterEventDto> = ArrayList<DeadLetterEventDto>()
        deadletterEvents.add(deadletterEventDto)

        val searchDeadLetterEventResponseDto: SearchDeadLetterEventResponseDto =
            SearchDeadLetterEventResponseDto()
        searchDeadLetterEventResponseDto.deadLetterEvents = deadletterEvents
        val pageInfoDto: PageInfoDto = PageInfoDto()
        pageInfoDto.current = 0
        pageInfoDto.total = 0
        searchDeadLetterEventResponseDto.page = pageInfoDto

        val transactionResultDto: TransactionResultDto = TransactionResultDto()
        val paymentInfoDto: PaymentInfoDto = PaymentInfoDto()
        paymentInfoDto.origin = "CHECKOUT"
        val paymentDetailInfoDto: PaymentDetailInfoDto = PaymentDetailInfoDto()
        paymentDetailInfoDto.rptId = "00000000000000"
        val details = ArrayList<PaymentDetailInfoDto>()
        details.add(paymentDetailInfoDto)
        paymentInfoDto.details = details
        val transactionInfoDto: TransactionInfoDto = TransactionInfoDto()
        transactionInfoDto.creationDate = OffsetDateTime.MIN

        transactionResultDto.transactionInfo = transactionInfoDto
        transactionResultDto.paymentInfo = paymentInfoDto

        val searchTransactionResponseDto: SearchTransactionResponseDto =
            SearchTransactionResponseDto()
        searchTransactionResponseDto.transactions.add(transactionResultDto)

        whenever(ecommerceHelpdeskServiceV1.getDeadletterTransactionsByFilter(any(), any(), any()))
            .thenReturn(Mono.just(searchDeadLetterEventResponseDto))

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactions(date, pageNumber, pageSize)
            )
            .expectNextMatches { response ->
                response.javaClass == ListDeadletterTransactions200ResponseDto::class.java &&
                    response.deadletterTransactions.isNotEmpty() &&
                    response.deadletterTransactions[0].transactionId == "N/A" &&
                    response.page.current == 0 &&
                    response.page.total == 0
            }
            .verifyComplete()

        verify(ecommerceHelpdeskServiceV1)
            .getDeadletterTransactionsByFilter(date, pageSize, pageNumber)
    }

    @Test
    fun `buildDeadletterTransactionDto obfuscate email when userInfo are available`() {
        val date: LocalDate = LocalDate.parse("2025-08-19")
        val pageNumber: Int = 0
        val pageSize: Int = 1

        val transactionInfo: DeadLetterTransactionInfoDto = DeadLetterTransactionInfoDto()
        transactionInfo.transactionId = "testTransactionId"
        transactionInfo.paymentGateway = "NPG"
        val deadletterEventDto: DeadLetterEventDto = DeadLetterEventDto()
        deadletterEventDto.data = "2025-08-19"
        deadletterEventDto.transactionInfo = transactionInfo

        val deadletterEvents: ArrayList<DeadLetterEventDto> = ArrayList<DeadLetterEventDto>()
        deadletterEvents.add(deadletterEventDto)

        val searchDeadLetterEventResponseDto: SearchDeadLetterEventResponseDto =
            SearchDeadLetterEventResponseDto()
        searchDeadLetterEventResponseDto.deadLetterEvents = deadletterEvents
        val pageInfoDto: PageInfoDto = PageInfoDto()
        pageInfoDto.current = 0
        pageInfoDto.total = 0
        searchDeadLetterEventResponseDto.page = pageInfoDto

        val transactionResultDto: TransactionResultDto = TransactionResultDto()
        val paymentInfoDto: PaymentInfoDto = PaymentInfoDto()
        paymentInfoDto.origin = "CHECKOUT"
        val paymentDetailInfoDto: PaymentDetailInfoDto = PaymentDetailInfoDto()
        paymentDetailInfoDto.rptId = "00000000000000"
        val details = ArrayList<PaymentDetailInfoDto>()
        details.add(paymentDetailInfoDto)
        paymentInfoDto.details = details
        val transactionInfoDto: TransactionInfoDto = TransactionInfoDto()
        transactionInfoDto.creationDate = OffsetDateTime.MIN

        transactionResultDto.transactionInfo = transactionInfoDto
        transactionResultDto.paymentInfo = paymentInfoDto

        val userInfo = UserInfoDto()
        userInfo.notificationEmail = "testmail@gmail.com"
        transactionResultDto.userInfo = userInfo

        val searchTransactionResponseDto: SearchTransactionResponseDto =
            SearchTransactionResponseDto()
        searchTransactionResponseDto.transactions.add(transactionResultDto)

        whenever(ecommerceHelpdeskServiceV1.getDeadletterTransactionsByFilter(any(), any(), any()))
            .thenReturn(Mono.just(searchDeadLetterEventResponseDto))

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any()))
            .thenReturn(Mono.just(searchTransactionResponseDto))

        whenever(ecommerceHelpdeskServiceV1.searchNpgOperations(any()))
            .thenReturn(Mono.just(SearchNpgOperationsResponseDto()))

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactions(date, pageNumber, pageSize)
            )
            .expectNextMatches { response ->
                response.javaClass == ListDeadletterTransactions200ResponseDto::class.java &&
                    response.deadletterTransactions.isNotEmpty() &&
                    response.deadletterTransactions[0].transactionId == "testTransactionId" &&
                    response.page.current == 0 &&
                    response.page.total == 0
            }
            .verifyComplete()

        verify(ecommerceHelpdeskServiceV1)
            .getDeadletterTransactionsByFilter(date, pageSize, pageNumber)
        verify(ecommerceHelpdeskServiceV1).searchTransactions("testTransactionId")
        verify(ecommerceHelpdeskServiceV1).searchNpgOperations("testTransactionId")
    }

    @Test
    fun `transition should never decrement counters below zero`() {
        val stats = CalendarStats(LocalDate.now().toString(), 0, 0, 0, 1)

        val finalizedFromNullStats = stats.transition(null, ActionType.Type.FINAL)
        val notFinalizedFromNullStats = stats.transition(null, ActionType.Type.NOT_FINAL)
        val finalizedFromOldStats =
            stats.transition(ActionType.Type.NOT_FINAL, ActionType.Type.FINAL)
        val notFinalizedFromOldStats =
            stats.transition(ActionType.Type.FINAL, ActionType.Type.NOT_FINAL)

        assertEquals(0, finalizedFromNullStats.notAnalyzed)
        assertEquals(0, notFinalizedFromNullStats.notAnalyzed)
        assertEquals(0, finalizedFromOldStats.notFinalized)
        assertEquals(0, notFinalizedFromOldStats.finalized)
    }

    @Test
    fun `transition should normalize negative counters on idempotent update`() {
        val stats = CalendarStats(LocalDate.now().toString(), -1, -2, -3, 1)

        val normalized = stats.transition(ActionType.Type.FINAL, ActionType.Type.FINAL)

        assertEquals(0, normalized.finalized)
        assertEquals(0, normalized.notFinalized)
        assertEquals(0, normalized.notAnalyzed)
    }

    @Test
    fun `addActionToDeadletterTransaction should save a deadletterTransactionAction`() {
        val transactionId = "testId"
        val userId = "userIdTest"
        val actionValueType = ActionType("test", ActionType.Type.NOT_FINAL)
        val actionValue = "test"
        val actionTypes = listOf(actionValueType)
        val searchTransactionResponseDto =
            SearchTransactionResponseDto().apply {
                transactions = buildList {
                    add(
                        TransactionResultDto().apply {
                            transactionInfo =
                                TransactionInfoDto().apply {
                                    creationDate = OffsetDateTime.now(ZoneOffset.UTC)
                                }
                        }
                    )
                }
            }
        actionConfig.types = actionTypes

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any()))
            .thenReturn(Mono.just(searchTransactionResponseDto))
        whenever(deadletterTransactionActionRepository.save(any())).thenAnswer {
            Mono.just(it.getArgument<Action>(0))
        }
        whenever(
                deadletterTransactionActionRepository
                    .findFirstByTransactionIdAndIdNotAndTimestampLessThanOrderByTimestampDesc(
                        any<String>(),
                        any<String>(),
                        any<Instant>(),
                    )
            )
            .thenReturn(Mono.empty())
        whenever(calendarStatsRepository.findByDate(any<LocalDate>())).thenReturn(Mono.empty())
        whenever(calendarStatsRepository.save(any<CalendarStats>())).thenAnswer {
            Mono.just(it.getArgument<CalendarStats>(0))
        }

        val resultMono =
            deadletterTransactionsService.addActionToDeadletterTransaction(
                transactionId,
                userId,
                actionValue,
            )

        StepVerifier.create(resultMono)
            .expectNextMatches {
                it.transactionId == transactionId &&
                    it.userId == userId &&
                    it.action.value == actionValue
            }
            .expectComplete()
            .verify()

        // Verify the object pass to the repository and his parameters
        val actionCaptor = argumentCaptor<Action>()
        verify(ecommerceHelpdeskServiceV1).searchTransactions(transactionId)
        verify(deadletterTransactionActionRepository).save(actionCaptor.capture())

        val newDeadLetterActionCapture = actionCaptor.firstValue

        assertNotNull(newDeadLetterActionCapture.id)
        assertNotNull(newDeadLetterActionCapture.timestamp)
        assertEquals(transactionId, newDeadLetterActionCapture.transactionId)
        assertEquals(userId, newDeadLetterActionCapture.userId)
        assertEquals(actionValue, newDeadLetterActionCapture.action.value)
    }

    @Test
    fun `addActionToDeadletterTransaction should save action without updating stats when creationDate is missing`() {
        val transactionId = "testId"
        val userId = "userIdTest"
        val actionValueType = ActionType("test", ActionType.Type.NOT_FINAL)
        val actionValue = "test"
        actionConfig.types = listOf(actionValueType)

        val searchTransactionResponseDto =
            SearchTransactionResponseDto().apply {
                transactions = buildList {
                    add(
                        TransactionResultDto().apply {
                            transactionInfo = TransactionInfoDto().apply { creationDate = null }
                        }
                    )
                }
            }

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any()))
            .thenReturn(Mono.just(searchTransactionResponseDto))
        whenever(deadletterTransactionActionRepository.save(any())).thenAnswer {
            Mono.just(it.getArgument<Action>(0))
        }
        whenever(
                deadletterTransactionActionRepository.findFirstByTransactionIdOrderByTimestampDesc(
                    any<String>()
                )
            )
            .thenReturn(Mono.empty())

        StepVerifier.create(
                deadletterTransactionsService.addActionToDeadletterTransaction(
                    transactionId,
                    userId,
                    actionValue,
                )
            )
            .expectNextMatches { it.transactionId == transactionId && it.userId == userId }
            .verifyComplete()

        verify(deadletterTransactionActionRepository).save(any())
        verify(calendarStatsRepository, never()).findByDate(any<LocalDate>())
        verify(calendarStatsRepository, never()).save(any<CalendarStats>())
    }

    @Test
    fun `addActionToDeadletterTransaction should return an InvalidActionValue`() {
        val transactionId = "testId"
        val userId = "userIdTest"
        val actionValueType = DtoV1("test", DtoV1.TypeEnum.NOT_FINAL)
        val actionValue = "wrong-value"
        val actionTypes = listOf(actionValueType)
        actionConfig.types = actionTypes.map { ActionType.fromDto(it) }

        val resultMono =
            deadletterTransactionsService.addActionToDeadletterTransaction(
                transactionId,
                userId,
                actionValue,
            )

        StepVerifier.create(resultMono).expectError(InvalidActionValue::class.java).verify()
    }

    @Test
    fun `addActionToDeadletterTransaction should return an InvalidTransactionId`() {
        val transactionId = "testId"
        val userId = "userIdTest"
        val actionValueType = DtoV1("test", DtoV1.TypeEnum.NOT_FINAL)
        val actionValue = "test"
        val actionTypes = listOf<DtoV1>(actionValueType)
        actionConfig.types = actionTypes.map { ActionType.fromDto(it) }

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any())).thenReturn(Mono.empty())

        val resultMono =
            deadletterTransactionsService.addActionToDeadletterTransaction(
                transactionId,
                userId,
                actionValue,
            )
        verify(ecommerceHelpdeskServiceV1).searchTransactions(transactionId)
        StepVerifier.create(resultMono).expectError(InvalidTransactionId::class.java).verify()
    }

    @Test
    fun `addActionToDeadletterTransactions should save multiple deadletterTransactionAction`() {
        val transactionIds = listOf("testId1", "testId2", "testId3")
        val userId = "userIdTest"
        val actionValueType = ActionType("test", ActionType.Type.NOT_FINAL)
        val actionValue = "test"
        val actionTypes = listOf(actionValueType)
        actionConfig.types = actionTypes

        val actions =
            transactionIds.map {
                Action(UUID.randomUUID().toString(), it, userId, actionValueType, Instant.now())
            }

        val input = DeadletterTransactionsActionInputDto(transactionIds, actionValue)

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any()))
            .thenReturn(Mono.just(SearchTransactionResponseDto()))

        whenever(
                deadletterTransactionActionRepository.findFirstByTransactionIdOrderByTimestampDesc(
                    any<String>()
                )
            )
            .thenReturn(Mono.empty())
        whenever(calendarStatsRepository.findByDate(any<LocalDate>())).thenReturn(Mono.empty())
        whenever(calendarStatsRepository.save(any<CalendarStats>())).thenAnswer {
            Mono.just(it.getArgument<CalendarStats>(0))
        }

        whenever(deadletterTransactionActionRepository.save(any())).thenAnswer {
            Mono.just(it.getArgument<Action>(0))
        }

        val resultMono =
            deadletterTransactionsService.addActionToDeadletterTransactions(input, userId)

        StepVerifier.create(resultMono).expectNextMatches { it.size == 3 }.expectComplete().verify()

        // Verify the object pass to the repository and his parameters
        val actionCaptor = argumentCaptor<Action>()
        verify(deadletterTransactionActionRepository, times(3)).save(actionCaptor.capture())

        actions.forEach {
            verify(ecommerceHelpdeskServiceV1).searchTransactions(it.transactionId)

            val newDeadLetterActionCapture = actionCaptor.firstValue

            assertNotNull(newDeadLetterActionCapture.id)
            assertNotNull(newDeadLetterActionCapture.timestamp)
            assertContains(transactionIds, newDeadLetterActionCapture.transactionId)
            assertEquals(newDeadLetterActionCapture.userId, it.userId)
            assertEquals(newDeadLetterActionCapture.action.value, it.action.value)
        }
    }

    @Test
    fun `addActionToDeadletterTransaction should fail when updateStats fails`() {
        val transactionId = "testId"
        val userId = "userIdTest"
        val actionValueType = ActionType("test", ActionType.Type.NOT_FINAL)
        val actionValue = "test"
        actionConfig.types = listOf(actionValueType)

        val searchTransactionResponseDto =
            SearchTransactionResponseDto().apply {
                transactions = buildList {
                    add(
                        TransactionResultDto().apply {
                            transactionInfo =
                                TransactionInfoDto().apply {
                                    creationDate = OffsetDateTime.now(ZoneOffset.UTC)
                                }
                        }
                    )
                }
            }

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any()))
            .thenReturn(Mono.just(searchTransactionResponseDto))
        whenever(
                deadletterTransactionActionRepository
                    .findFirstByTransactionIdAndIdNotAndTimestampLessThanOrderByTimestampDesc(
                        any<String>(),
                        any<String>(),
                        any<Instant>(),
                    )
            )
            .thenReturn(Mono.empty())
        whenever(deadletterTransactionActionRepository.save(any())).thenAnswer {
            Mono.just(it.getArgument<Action>(0))
        }
        whenever(calendarStatsRepository.findByDate(any<LocalDate>())).thenReturn(Mono.empty())
        whenever(calendarStatsRepository.save(any<CalendarStats>()))
            .thenReturn(Mono.error(RuntimeException("stats save failed")))

        StepVerifier.create(
                deadletterTransactionsService.addActionToDeadletterTransaction(
                    transactionId,
                    userId,
                    actionValue,
                )
            )
            .expectErrorMatches { it is RuntimeException && it.message == "stats save failed" }
            .verify()
    }

    @Test
    fun `addActionToDeadletterTransactions should fail when updateStats fails`() {
        val transactionIds = listOf("testId1")
        val userId = "userIdTest"
        val actionValueType = ActionType("test", ActionType.Type.NOT_FINAL)
        val actionValue = "test"
        actionConfig.types = listOf(actionValueType)

        val searchTransactionResponseDto =
            SearchTransactionResponseDto().apply {
                transactions = buildList {
                    add(
                        TransactionResultDto().apply {
                            transactionInfo =
                                TransactionInfoDto().apply {
                                    creationDate = OffsetDateTime.now(ZoneOffset.UTC)
                                }
                        }
                    )
                }
            }

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any()))
            .thenReturn(Mono.just(searchTransactionResponseDto))
        whenever(
                deadletterTransactionActionRepository
                    .findFirstByTransactionIdAndIdNotAndTimestampLessThanOrderByTimestampDesc(
                        any<String>(),
                        any<String>(),
                        any<Instant>(),
                    )
            )
            .thenReturn(Mono.empty())
        whenever(deadletterTransactionActionRepository.save(any())).thenAnswer {
            Mono.just(it.getArgument<Action>(0))
        }
        whenever(calendarStatsRepository.findByDate(any<LocalDate>())).thenReturn(Mono.empty())
        whenever(calendarStatsRepository.save(any<CalendarStats>()))
            .thenReturn(Mono.error(RuntimeException("stats save failed")))

        StepVerifier.create(
                deadletterTransactionsService.addActionToDeadletterTransactions(
                    DeadletterTransactionsActionInputDto(transactionIds, actionValue),
                    userId,
                )
            )
            .expectErrorMatches { it is RuntimeException && it.message == "stats save failed" }
            .verify()
    }

    @Test
    fun `addActionToDeadletterTransactions should save actions without updating stats when creationDate is missing`() {
        val transactionIds = listOf("testId1", "testId2")
        val userId = "userIdTest"
        val actionValueType = ActionType("test", ActionType.Type.NOT_FINAL)
        val actionValue = "test"
        actionConfig.types = listOf(actionValueType)

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any())).thenAnswer {
            Mono.just(
                SearchTransactionResponseDto().apply {
                    transactions = buildList {
                        add(
                            TransactionResultDto().apply {
                                transactionInfo = TransactionInfoDto().apply { creationDate = null }
                            }
                        )
                    }
                }
            )
        }
        whenever(deadletterTransactionActionRepository.save(any())).thenAnswer {
            Mono.just(it.getArgument<Action>(0))
        }
        whenever(
                deadletterTransactionActionRepository.findFirstByTransactionIdOrderByTimestampDesc(
                    any<String>()
                )
            )
            .thenReturn(Mono.empty())

        val resultMono =
            deadletterTransactionsService.addActionToDeadletterTransactions(
                DeadletterTransactionsActionInputDto(transactionIds, actionValue),
                userId,
            )

        StepVerifier.create(resultMono).expectNextMatches { it.size == 2 }.verifyComplete()

        verify(deadletterTransactionActionRepository, times(2)).save(any())
        verify(calendarStatsRepository, never()).findByDate(any<LocalDate>())
        verify(calendarStatsRepository, never()).save(any<CalendarStats>())
    }

    @Test
    fun `addActionToDeadletterTransactions should return an InvalidActionValue`() {
        val transactionIds = listOf("testId1", "testId2")
        val userId = "userIdTest"
        val actionValueType = DtoV1("test", DtoV1.TypeEnum.NOT_FINAL)
        val actionValue = "wrong-value"
        val actionTypes = listOf(actionValueType)
        actionConfig.types = actionTypes.map { ActionType.fromDto(it) }

        val input = DeadletterTransactionsActionInputDto(transactionIds, actionValue)

        val resultMono =
            deadletterTransactionsService.addActionToDeadletterTransactions(input, userId)

        StepVerifier.create(resultMono).expectError(InvalidActionValue::class.java).verify()
    }

    @Test
    fun `addActionToDeadletterTransactions should return an InvalidTransactionId`() {
        val transactionIds = listOf("testId1", "testId2")
        val userId = "userIdTest"
        val actionValueType = DtoV1("test", DtoV1.TypeEnum.NOT_FINAL)
        val actionValue = "test"
        val actionTypes = listOf(actionValueType)
        actionConfig.types = actionTypes.map { ActionType.fromDto(it) }

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any())).thenReturn(Mono.empty())

        val input = DeadletterTransactionsActionInputDto(transactionIds, actionValue)
        val resultMono =
            deadletterTransactionsService.addActionToDeadletterTransactions(input, userId)

        StepVerifier.create(resultMono).expectError(InvalidTransactionId::class.java).verify()
        verify(deadletterTransactionActionRepository, never()).save(any())
    }

    private fun searchResponseWithCreationDate(date: OffsetDateTime) =
        SearchTransactionResponseDto().apply {
            transactions = buildList {
                add(
                    TransactionResultDto().apply {
                        transactionInfo = TransactionInfoDto().apply { creationDate = date }
                    }
                )
            }
        }

    @Test
    fun `addActionToDeadletterTransactions should update stats once per day aggregating transitions`() {
        val transactionIds = listOf("t1", "t2", "t3", "t1")
        val userId = "userIdTest"
        val finalAction = ActionType("final", ActionType.Type.FINAL)
        val notFinalAction = ActionType("notFinal", ActionType.Type.NOT_FINAL)
        actionConfig.types = listOf(finalAction, notFinalAction)
        val creationDate = OffsetDateTime.now(ZoneOffset.UTC)

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any()))
            .thenReturn(Mono.just(searchResponseWithCreationDate(creationDate)))
        // t1 had NOT_FINAL, t2 and t3 had no previous action
        whenever(
                deadletterTransactionActionRepository
                    .findFirstByTransactionIdAndIdNotAndTimestampLessThanOrderByTimestampDesc(
                        eq("t1"),
                        any<String>(),
                        any<Instant>(),
                    )
            )
            .thenReturn(Mono.just(Action("a", "t1", userId, notFinalAction, Instant.now())))
        whenever(
                deadletterTransactionActionRepository
                    .findFirstByTransactionIdAndIdNotAndTimestampLessThanOrderByTimestampDesc(
                        eq("t2"),
                        any<String>(),
                        any<Instant>(),
                    )
            )
            .thenReturn(Mono.empty())
        whenever(
                deadletterTransactionActionRepository
                    .findFirstByTransactionIdAndIdNotAndTimestampLessThanOrderByTimestampDesc(
                        eq("t3"),
                        any<String>(),
                        any<Instant>(),
                    )
            )
            .thenReturn(Mono.empty())
        whenever(deadletterTransactionActionRepository.save(any())).thenAnswer {
            Mono.just(it.getArgument<Action>(0))
        }
        whenever(calendarStatsRepository.findByDate(any<LocalDate>()))
            .thenReturn(Mono.just(CalendarStats(creationDate.toLocalDate().toString(), 0, 1, 5, 1)))
        whenever(calendarStatsRepository.save(any<CalendarStats>())).thenAnswer {
            Mono.just(it.getArgument<CalendarStats>(0))
        }

        StepVerifier.create(
                deadletterTransactionsService.addActionToDeadletterTransactions(
                    DeadletterTransactionsActionInputDto(transactionIds, "final"),
                    userId,
                )
            )
            .expectNextMatches { actions ->
                actions.map { it.transactionId } == listOf("t1", "t2", "t3")
            }
            .verifyComplete()

        verify(deadletterTransactionActionRepository, times(3)).save(any())
        val statsCaptor = argumentCaptor<CalendarStats>()
        verify(calendarStatsRepository, times(1)).save(statsCaptor.capture())
        assertEquals(3, statsCaptor.firstValue.finalized)
        assertEquals(0, statsCaptor.firstValue.notFinalized)
        assertEquals(3, statsCaptor.firstValue.notAnalyzed)
    }

    @Test
    fun `addActionToDeadletterTransactions should update stats for saved actions when another save fails`() {
        val userId = "userIdTest"
        val finalAction = ActionType("final", ActionType.Type.FINAL)
        actionConfig.types = listOf(finalAction)
        val creationDate = OffsetDateTime.now(ZoneOffset.UTC)

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any()))
            .thenReturn(Mono.just(searchResponseWithCreationDate(creationDate)))
        whenever(
                deadletterTransactionActionRepository
                    .findFirstByTransactionIdAndIdNotAndTimestampLessThanOrderByTimestampDesc(
                        any<String>(),
                        any<String>(),
                        any<Instant>(),
                    )
            )
            .thenReturn(Mono.empty())
        whenever(deadletterTransactionActionRepository.save(any())).thenAnswer {
            val action = it.getArgument<Action>(0)
            if (action.transactionId == "t2") Mono.error<Action>(RuntimeException("save failed"))
            else Mono.just(action)
        }
        whenever(calendarStatsRepository.findByDate(any<LocalDate>())).thenReturn(Mono.empty())
        whenever(calendarStatsRepository.save(any<CalendarStats>())).thenAnswer {
            Mono.just(it.getArgument<CalendarStats>(0))
        }

        StepVerifier.create(
                deadletterTransactionsService.addActionToDeadletterTransactions(
                    DeadletterTransactionsActionInputDto(listOf("t1", "t2", "t3"), "final"),
                    userId,
                )
            )
            .expectErrorMatches { it is RuntimeException && it.message == "save failed" }
            .verify()

        val statsCaptor = argumentCaptor<CalendarStats>()
        verify(calendarStatsRepository, times(1)).save(statsCaptor.capture())
        assertEquals(2, statsCaptor.firstValue.finalized)
    }

    @Test
    fun `addActionToDeadletterTransactions should retry stats update on optimistic locking failure`() {
        val userId = "userIdTest"
        val finalAction = ActionType("final", ActionType.Type.FINAL)
        actionConfig.types = listOf(finalAction)
        val creationDate = OffsetDateTime.now(ZoneOffset.UTC)

        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any()))
            .thenReturn(Mono.just(searchResponseWithCreationDate(creationDate)))
        whenever(
                deadletterTransactionActionRepository
                    .findFirstByTransactionIdAndIdNotAndTimestampLessThanOrderByTimestampDesc(
                        any<String>(),
                        any<String>(),
                        any<Instant>(),
                    )
            )
            .thenReturn(Mono.empty())
        whenever(deadletterTransactionActionRepository.save(any())).thenAnswer {
            Mono.just(it.getArgument<Action>(0))
        }
        whenever(calendarStatsRepository.findByDate(any<LocalDate>()))
            .thenReturn(
                Mono.just(CalendarStats(creationDate.toLocalDate().toString(), 0, 0, null, 1))
            )
        whenever(calendarStatsRepository.save(any<CalendarStats>()))
            .thenReturn(
                Mono.error(org.springframework.dao.OptimisticLockingFailureException("conflict"))
            )
            .thenAnswer { Mono.just(it.getArgument<CalendarStats>(0)) }

        StepVerifier.create(
                deadletterTransactionsService.addActionToDeadletterTransactions(
                    DeadletterTransactionsActionInputDto(listOf("t1"), "final"),
                    userId,
                )
            )
            .expectNextMatches { it.size == 1 }
            .verifyComplete()

        verify(calendarStatsRepository, times(2)).findByDate(any<LocalDate>())
        verify(calendarStatsRepository, times(2)).save(any<CalendarStats>())
    }

    @Test
    fun `listActionsForDeadletterTransaction should return all the action associated with a certain transactionId`() {
        val transactionId = "testId"
        val userId = "userIdTest"
        val actionValueType = ActionType("test", ActionType.Type.NOT_FINAL)

        val action: Action =
            Action(
                UUID.randomUUID().toString(),
                transactionId,
                userId,
                actionValueType,
                Instant.now(),
            )

        whenever(deadletterTransactionActionRepository.findByTransactionId(any()))
            .thenReturn(Flux.just(action))

        val resultFlux =
            deadletterTransactionsService.listActionsForDeadletterTransaction(transactionId, userId)

        StepVerifier.create(resultFlux).expectNext(action).expectComplete().verify()

        // Verify the object pass to the repository and his parameters
        val actionCaptor = argumentCaptor<String>()
        verify(deadletterTransactionActionRepository).findByTransactionId(actionCaptor.capture())

        val transactionIdValuePassed = actionCaptor.firstValue
        assertEquals(transactionIdValuePassed, transactionId)
    }

    @Test
    fun `listActionsForDeadletterTransactions should return all the action associated with a list of transactionIds`() {
        val transactionId = "testId"
        val userId = "userIdTest"
        val actionValueType = ActionType("test", ActionType.Type.NOT_FINAL)

        val action =
            Action(
                UUID.randomUUID().toString(),
                transactionId,
                userId,
                actionValueType,
                Instant.now(),
            )

        whenever(deadletterTransactionActionRepository.findAllByTransactionIdIn(any()))
            .thenReturn(Flux.just(action))

        val resultFlux =
            deadletterTransactionsService.listActionsForDeadletterTransactions(
                DeadletterTransactionActionsRequestDto(listOf(transactionId))
            )

        val result =
            DeadletterTransactionActionDto(
                action.id,
                action.transactionId,
                action.userId,
                action.action.toDto<DtoV2>(),
                action.timestamp.atOffset(ZoneOffset.UTC),
            )

        StepVerifier.create(resultFlux).expectNext(listOf(result)).expectComplete().verify()

        // Verify the object pass to the repository and his parameters
        val actionCaptor = argumentCaptor<List<String>>()
        verify(deadletterTransactionActionRepository)
            .findAllByTransactionIdIn(actionCaptor.capture())

        val transactionIdValuePassed = actionCaptor.firstValue
        assertEquals(transactionIdValuePassed, listOf(transactionId))
    }

    @Test
    fun `getDeadletterTransactionsByDateRange should return a ListDeadletterTransactions200ResponseDto V2 with elements`() {

        val fromDate = LocalDate.parse("2025-01-01")
        val toDate = LocalDate.parse("2025-01-02")
        val pageNumber = 0
        val pageSize = 10

        val deadLetterEventV2 =
            DeadLetterEventDto().apply {
                transactionInfo =
                    DeadLetterTransactionInfoDto().apply {
                        transactionId = "transactionIdV2"
                        paymentGateway = "NPG"
                    }
            }

        val searchResponseV2 =
            SearchDeadLetterEventResponseDto().apply {
                deadLetterEvents = listOf(deadLetterEventV2)
                page =
                    PageInfoDto().apply {
                        current = 0
                        total = 1
                        results = 1
                    }
            }

        val transactionResultV2 =
            TransactionResultDto().apply {
                transactionInfo =
                    TransactionInfoDto().apply { eventStatus = TransactionStatusDto.CLOSED }
            }

        val searchTransactionResponseV2 =
            SearchTransactionResponseDto().apply {
                transactions = mutableListOf(transactionResultV2)
            }

        whenever(
                ecommerceHelpdeskServiceV1.getDeadletterTransactionsByDateRange(
                    any(),
                    any(),
                    any(),
                    any(),
                )
            )
            .thenReturn(Mono.just(searchResponseV2))

        whenever(ecommerceHelpdeskServiceV1.searchTransactions("transactionIdV2"))
            .thenReturn(Mono.just(searchTransactionResponseV2))

        whenever(ecommerceHelpdeskServiceV1.searchNpgOperations("transactionIdV2"))
            .thenReturn(
                Mono.just(
                    it.pagopa.generated.ecommerce.helpdesk.model.SearchNpgOperationsResponseDto()
                )
            )

        val resultMono =
            deadletterTransactionsService.getDeadletterTransactionsByDateRange(
                fromDate,
                toDate,
                pageNumber,
                pageSize,
            )

        StepVerifier.create(resultMono)
            .expectNextMatches { response ->
                response is
                    it.pagopa.generated.ecommerce.watchdog.deadletter.v2.model.ListDeadletterTransactions200ResponseDto &&
                    response.deadletterTransactions.size == 1 &&
                    response.deadletterTransactions[0].transactionId == "transactionIdV2" &&
                    response.page.total == 1
            }
            .verifyComplete()

        verify(ecommerceHelpdeskServiceV1)
            .getDeadletterTransactionsByDateRange(fromDate, toDate, pageSize, pageNumber)
        verify(ecommerceHelpdeskServiceV1).searchTransactions("transactionIdV2")
        verify(ecommerceHelpdeskServiceV1).searchNpgOperations("transactionIdV2")
    }

    @Test
    fun `getDeadletterTransactionsWithActionsByDateRange should return transactions enriched with their actions`() {
        val fromDate = LocalDate.parse("2025-01-01")
        val toDate = LocalDate.parse("2025-01-02")

        fun deadLetterEvent(id: String) =
            DeadLetterEventDto().apply {
                transactionInfo =
                    DeadLetterTransactionInfoDto().apply {
                        transactionId = id
                        paymentGateway = "NPG"
                    }
            }

        whenever(
                ecommerceHelpdeskServiceV1.getDeadletterTransactionsByDateRange(
                    any(),
                    any(),
                    any(),
                    any(),
                )
            )
            .thenReturn(
                Mono.just(
                    SearchDeadLetterEventResponseDto().apply {
                        deadLetterEvents = listOf(deadLetterEvent("tx1"), deadLetterEvent("tx2"))
                        page =
                            PageInfoDto().apply {
                                current = 0
                                total = 1
                                results = 2
                            }
                    }
                )
            )
        whenever(ecommerceHelpdeskServiceV1.searchTransactions(any()))
            .thenReturn(
                Mono.just(
                    SearchTransactionResponseDto().apply {
                        transactions = mutableListOf(TransactionResultDto())
                    }
                )
            )
        whenever(ecommerceHelpdeskServiceV1.searchNpgOperations(any()))
            .thenReturn(
                Mono.just(
                    it.pagopa.generated.ecommerce.helpdesk.model.SearchNpgOperationsResponseDto()
                )
            )
        val action =
            Action(
                UUID.randomUUID().toString(),
                "tx1",
                "userIdTest",
                ActionType("test", ActionType.Type.NOT_FINAL),
                Instant.now(),
            )
        whenever(deadletterTransactionActionRepository.findAllByTransactionIdIn(any()))
            .thenReturn(Flux.just(action))

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactionsWithActionsByDateRange(
                    fromDate,
                    toDate,
                    0,
                    10,
                )
            )
            .expectNextMatches { response ->
                response.page.results == 2 &&
                    response.deadletterTransactions.map { it.transactionId } ==
                        listOf("tx1", "tx2") &&
                    response.deadletterTransactions[0].actions.map { it.id } == listOf(action.id) &&
                    response.deadletterTransactions[1].actions.isEmpty() &&
                    // kotlin EmptyList cannot be serialized in native image
                    response.deadletterTransactions[1].actions is java.util.ArrayList<*>
            }
            .verifyComplete()

        val idsCaptor = argumentCaptor<List<String>>()
        verify(deadletterTransactionActionRepository).findAllByTransactionIdIn(idsCaptor.capture())
        assertEquals(listOf("tx1", "tx2"), idsCaptor.firstValue.sorted())
    }

    @Test
    fun `getDeadletterTransactionsWithActionsByDateRange should propagate helpdesk errors`() {
        whenever(
                ecommerceHelpdeskServiceV1.getDeadletterTransactionsByDateRange(
                    any(),
                    any(),
                    any(),
                    any(),
                )
            )
            .thenReturn(Mono.error(RuntimeException("helpdesk unavailable")))

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactionsWithActionsByDateRange(
                    LocalDate.now(),
                    LocalDate.now(),
                    0,
                    10,
                )
            )
            .expectErrorMatches { it is RuntimeException && it.message == "helpdesk unavailable" }
            .verify()

        verify(deadletterTransactionActionRepository, never()).findAllByTransactionIdIn(any())
    }

    @Test
    fun `getDeadletterTransactionsWithActionsByDateRange should return an empty list when helpdesk finds no results`() {
        whenever(
                ecommerceHelpdeskServiceV1.getDeadletterTransactionsByDateRange(
                    any(),
                    any(),
                    any(),
                    any(),
                )
            )
            .thenReturn(Mono.error(helpdeskError(404)))
        whenever(deadletterTransactionActionRepository.findAllByTransactionIdIn(any()))
            .thenReturn(Flux.empty())

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactionsWithActionsByDateRange(
                    LocalDate.now(),
                    LocalDate.now(),
                    0,
                    10,
                )
            )
            .assertNext { response ->
                assertEquals(0, response.deadletterTransactions.size)
                assertEquals(0, response.page.total)
            }
            .verifyComplete()
    }

    @Test
    fun `getDeadletterTransactionsWithActionsByDateRange should map an invalid range to InvalidDateRangeException`() {
        val detail = "Invalid time range: time range must not exceed [7] days"
        whenever(
                ecommerceHelpdeskServiceV1.getDeadletterTransactionsByDateRange(
                    any(),
                    any(),
                    any(),
                    any(),
                )
            )
            .thenReturn(Mono.error(helpdeskError(400, """{"detail":"$detail"}""")))

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactionsWithActionsByDateRange(
                    LocalDate.now(),
                    LocalDate.now().plusDays(10),
                    0,
                    10,
                )
            )
            .expectErrorMatches { it is InvalidDateRangeException && it.message == detail }
            .verify()

        verify(deadletterTransactionActionRepository, never()).findAllByTransactionIdIn(any())
    }

    private fun helpdeskError(status: Int, body: String = "") =
        WebClientResponseException.create(
            status,
            "helpdesk error",
            HttpHeaders().apply { add(HttpHeaders.CONTENT_TYPE, "application/json") },
            body.toByteArray(),
            StandardCharsets.UTF_8,
        )

    @Test
    fun `getDeadletterTransactionsByDateRange should return empty response on client error`() {
        val fromDate = LocalDate.now()
        val toDate = LocalDate.now()

        whenever(
                ecommerceHelpdeskServiceV1.getDeadletterTransactionsByDateRange(
                    any(),
                    any(),
                    any(),
                    any(),
                )
            )
            .thenReturn(Mono.error(RuntimeException("Service Down")))

        val resultMono =
            deadletterTransactionsService.getDeadletterTransactionsByDateRange(
                fromDate,
                toDate,
                0,
                10,
            )

        StepVerifier.create(resultMono)
            .expectNextMatches { response ->
                response.deadletterTransactions.isEmpty() && response.page.total == 0
            }
            .verifyComplete()
    }

    @Test
    fun `addNoteToDeadLetterTransaction should return the Note saved without error`() {

        val note =
            Note("testId", "test", "transactionId", "usertestId", Instant.now(), Instant.now())

        whenever(deadletterTransactionsNoteRepo.countByTransactionId(any<String>()))
            .thenReturn(Mono.just(0L))
        whenever(deadletterTransactionsNoteRepo.save(any())).thenReturn(Mono.just(note))

        val resultMono =
            deadletterTransactionsService.addNoteToDeadLetterTransaction(
                "test",
                "usertestId",
                "transactionId",
            )

        StepVerifier.create(resultMono)
            .expectNextMatches { response ->
                response is it.pagopa.generated.ecommerce.watchdog.deadletter.v1.model.NoteDto &&
                    response.noteId == "testId" &&
                    response.transactionId == "transactionId" &&
                    response.note == "test"
            }
            .verifyComplete()
    }

    @Test
    fun `addNoteToDeadLetterTransaction should return InvalidTransactionId because the transactionId doen't exist`() {

        whenever(deadletterTransactionsNoteRepo.countByTransactionId(any<String>()))
            .thenReturn(Mono.just(0L))
        whenever(deadletterTransactionsNoteRepo.save(any())).thenReturn(Mono.empty())

        val resultMono =
            deadletterTransactionsService.addNoteToDeadLetterTransaction(
                "test",
                "usertestId",
                "transactionId",
            )

        StepVerifier.create(resultMono).expectError(InvalidTransactionId::class.java).verify()
    }

    @Test
    fun `addNoteToDeadLetterTransaction should return NotesLimitException because there are too many notes already`() {

        whenever(deadletterTransactionsNoteRepo.countByTransactionId(any<String>()))
            .thenReturn(Mono.just(noteNumLimit + 1))

        val resultMono =
            deadletterTransactionsService.addNoteToDeadLetterTransaction(
                "test",
                "usertestId",
                "transactionId",
            )

        StepVerifier.create(resultMono).expectError(NotesLimitException::class.java).verify()
    }

    @Test
    fun `addNoteToDeadLetterTransactions should return the Notes saved without error`() {

        whenever(deadletterTransactionsNoteRepo.countByTransactionId(any<String>()))
            .thenReturn(Mono.just(0L))
        whenever(deadletterTransactionsNoteRepo.save(any())).thenAnswer {
            Mono.just(it.getArgument<Note>(0))
        }

        val result =
            deadletterTransactionsService.addNoteToDeadLetterTransactions(
                "test",
                "usertestId",
                listOf("transactionId1", "transactionId2"),
            )

        StepVerifier.create(result)
            .thenConsumeWhile {
                it.note == "test" &&
                    listOf("transactionId1", "transactionId2").contains(it.transactionId)
            }
            .verifyComplete()
    }

    @Test
    fun `addNoteToDeadLetterTransactions should return NotesLimitException because there are too many notes already`() {

        whenever(deadletterTransactionsNoteRepo.countByTransactionId(any<String>()))
            .thenReturn(Mono.just(noteNumLimit + 1))

        val resultMono =
            deadletterTransactionsService.addNoteToDeadLetterTransactions(
                "test",
                "usertestId",
                listOf("transactionId1", "transactionId2"),
            )

        StepVerifier.create(resultMono).expectError(NotesLimitException::class.java).verify()
    }

    @Test
    fun `getAllNotesByTransactionIdList should return the TransactionNotesDto without error`() {
        val now = Instant.now()
        val note = Note("testId", "test", "transactionId", "usertestId", now, now)
        val note2 =
            Note(
                "testId",
                "test",
                "transactionId",
                "usertestId",
                now.plusSeconds(30),
                now.plusSeconds(30),
            )
        val notes: ArrayList<Note> = ArrayList()
        notes.add(note2)
        notes.add(note)

        val transactionIdList = notes.map { it.transactionId }

        whenever(deadletterTransactionsNoteRepo.findAllByTransactionIdIn(any()))
            .thenReturn(Flux.fromIterable(notes))

        val resultMono =
            deadletterTransactionsService.getAllNotesByTransactionIdList(transactionIdList)

        StepVerifier.create(resultMono)
            .expectNextMatches { response ->
                response is
                    it.pagopa.generated.ecommerce.watchdog.deadletter.v1.model.TransactionNotesDto &&
                    response.notesList.size == 2 &&
                    response.transactionId == "transactionId" &&
                    // Check the cronological order of the result
                    response.notesList[0].createdAt < response.notesList[1].createdAt
            }
            .verifyComplete()
    }

    @Test
    fun `getAllNotesByTransactionIdList should return an empty result if the findAllByTransactionIdIn don't find any notes`() {
        val now = Instant.now()
        val note = Note("testId", "test", "transactionId", "usertestId", now, now)
        val note2 =
            Note(
                "testId",
                "test",
                "transactionId",
                "usertestId",
                now.plusSeconds(30),
                now.plusSeconds(30),
            )
        val notes: ArrayList<Note> = ArrayList()
        notes.add(note2)
        notes.add(note)

        val transactionIdList = notes.map { it.transactionId }

        whenever(deadletterTransactionsNoteRepo.findAllByTransactionIdIn(any()))
            .thenReturn(Flux.empty())

        val resultFlux =
            deadletterTransactionsService.getAllNotesByTransactionIdList(transactionIdList)

        StepVerifier.create(resultFlux).expectComplete()
    }

    @Test
    fun `updateNote should return the count of the modified notes`() {
        whenever(
                deadletterTransactionsNoteRepo.updateNoteByIdIfRecent(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            )
            .thenReturn(Mono.just<Long>(1L))

        val resultMono = deadletterTransactionsService.updateNote("idTest", "test", "userId")

        StepVerifier.create(resultMono)
            .expectNextMatches { response -> response > 0 }
            .verifyComplete()
    }

    @Test
    fun `updateNote should return error because update fail`() {
        whenever(
                deadletterTransactionsNoteRepo.updateNoteByIdIfRecent(
                    any(),
                    any(),
                    any(),
                    any(),
                    any(),
                )
            )
            .thenReturn(Mono.just<Long>(0L))

        val resultMono = deadletterTransactionsService.updateNote("idTest", "test", "userId")

        StepVerifier.create(resultMono).expectError(InvalidNoteId::class.java).verify()
    }

    @Test
    fun `deleteNote should return without error because the delete on db worked`() {

        whenever(
                deadletterTransactionsNoteRepo.deleteByIdAndUserIdAndCreatedAtAfter(
                    any(),
                    any(),
                    any(),
                )
            )
            .thenReturn(Mono.just<Long>(1L))

        val resultMono = deadletterTransactionsService.deleteNote("idTest", "userId")

        StepVerifier.create(resultMono)
            .expectNextMatches { result -> result is Unit }
            .verifyComplete()
    }

    @Test
    fun `deleteNote should return error because the delete fail`() {

        whenever(
                deadletterTransactionsNoteRepo.deleteByIdAndUserIdAndCreatedAtAfter(
                    any(),
                    any(),
                    any(),
                )
            )
            .thenReturn(Mono.just<Long>(0L))

        val resultMono = deadletterTransactionsService.deleteNote("idTest", "userId")

        StepVerifier.create(resultMono).expectError(InvalidNoteId::class.java).verify()
    }

    @Test
    fun `getDeadletterTransactionsByDateRange should populate nodoDetails when paymentToken is present`() {
        val fromDate = LocalDate.parse("2025-01-01")
        val toDate = LocalDate.parse("2025-01-02")
        val pageNumber = 0
        val pageSize = 10
        val paymentToken = "paymentToken123"

        val nodoResponse = PositionPaymentSnapshotDtoDto().apply { status = "PAID" }

        val deadLetterEvent =
            DeadLetterEventDto().apply {
                transactionInfo =
                    DeadLetterTransactionInfoDto().apply {
                        transactionId = "transactionIdV2"
                        paymentGateway = "NPG"
                        paymentTokens = listOf(paymentToken)
                    }
            }

        val searchResponse =
            SearchDeadLetterEventResponseDto().apply {
                deadLetterEvents = listOf(deadLetterEvent)
                page =
                    PageInfoDto().apply {
                        current = 0
                        total = 1
                        results = 1
                    }
            }

        val transactionResult =
            TransactionResultDto().apply {
                transactionInfo =
                    TransactionInfoDto().apply { eventStatus = TransactionStatusDto.CLOSED }
            }

        val searchTransactionResponse =
            SearchTransactionResponseDto().apply { transactions = mutableListOf(transactionResult) }

        whenever(
                ecommerceHelpdeskServiceV1.getDeadletterTransactionsByDateRange(
                    any(),
                    any(),
                    any(),
                    any(),
                )
            )
            .thenReturn(Mono.just(searchResponse))

        whenever(ecommerceHelpdeskServiceV1.searchTransactions("transactionIdV2"))
            .thenReturn(Mono.just(searchTransactionResponse))

        whenever(ecommerceHelpdeskServiceV1.searchNpgOperations("transactionIdV2"))
            .thenReturn(Mono.just(SearchNpgOperationsResponseDto()))

        whenever(nodoTechnicalSupportClient.paymentTokenPaymentTokenGet(paymentToken))
            .thenReturn(Mono.just(nodoResponse))

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactionsByDateRange(
                    fromDate,
                    toDate,
                    pageNumber,
                    pageSize,
                )
            )
            .expectNextMatches { response ->
                response.deadletterTransactions.size == 1 &&
                    response.deadletterTransactions[0].nodoDetails != null &&
                    response.deadletterTransactions[0].nodoStatus == "PAID"
            }
            .verifyComplete()

        verify(nodoTechnicalSupportClient).paymentTokenPaymentTokenGet(paymentToken)
    }

    @Test
    fun `getDeadletterTransactionsByDateRange should have null nodoDetails when paymentToken is absent`() {
        val fromDate = LocalDate.parse("2025-01-01")
        val toDate = LocalDate.parse("2025-01-02")

        val deadLetterEvent =
            DeadLetterEventDto().apply {
                transactionInfo =
                    DeadLetterTransactionInfoDto().apply {
                        transactionId = "transactionIdV2"
                        paymentGateway = "NPG"
                        paymentTokens = emptyList() // nessun paymentToken
                    }
            }

        val searchResponse =
            SearchDeadLetterEventResponseDto().apply {
                deadLetterEvents = listOf(deadLetterEvent)
                page =
                    PageInfoDto().apply {
                        current = 0
                        total = 1
                        results = 1
                    }
            }

        whenever(
                ecommerceHelpdeskServiceV1.getDeadletterTransactionsByDateRange(
                    any(),
                    any(),
                    any(),
                    any(),
                )
            )
            .thenReturn(Mono.just(searchResponse))

        whenever(ecommerceHelpdeskServiceV1.searchTransactions("transactionIdV2"))
            .thenReturn(Mono.just(SearchTransactionResponseDto()))

        whenever(ecommerceHelpdeskServiceV1.searchNpgOperations("transactionIdV2"))
            .thenReturn(Mono.just(SearchNpgOperationsResponseDto()))

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactionsByDateRange(
                    fromDate,
                    toDate,
                    0,
                    10,
                )
            )
            .expectNextMatches { response ->
                response.deadletterTransactions.size == 1 &&
                    response.deadletterTransactions[0].nodoDetails == null &&
                    response.deadletterTransactions[0].nodoStatus == null
            }
            .verifyComplete()

        verify(nodoTechnicalSupportClient, never()).paymentTokenPaymentTokenGet(any())
    }

    @Test
    fun `getDeadletterTransactionsByDateRange should have null nodoDetails on nodo client error`() {
        val fromDate = LocalDate.parse("2025-01-01")
        val toDate = LocalDate.parse("2025-01-02")
        val paymentToken = "paymentToken123"

        val deadLetterEvent =
            DeadLetterEventDto().apply {
                transactionInfo =
                    DeadLetterTransactionInfoDto().apply {
                        transactionId = "transactionIdV2"
                        paymentGateway = "NPG"
                        paymentTokens = listOf(paymentToken)
                    }
            }

        val searchResponse =
            SearchDeadLetterEventResponseDto().apply {
                deadLetterEvents = listOf(deadLetterEvent)
                page =
                    PageInfoDto().apply {
                        current = 0
                        total = 1
                        results = 1
                    }
            }

        whenever(
                ecommerceHelpdeskServiceV1.getDeadletterTransactionsByDateRange(
                    any(),
                    any(),
                    any(),
                    any(),
                )
            )
            .thenReturn(Mono.just(searchResponse))

        whenever(ecommerceHelpdeskServiceV1.searchTransactions("transactionIdV2"))
            .thenReturn(Mono.just(SearchTransactionResponseDto()))

        whenever(ecommerceHelpdeskServiceV1.searchNpgOperations("transactionIdV2"))
            .thenReturn(Mono.just(SearchNpgOperationsResponseDto()))

        whenever(nodoTechnicalSupportClient.paymentTokenPaymentTokenGet(paymentToken))
            .thenReturn(Mono.error(RuntimeException("Nodo unavailable")))

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactionsByDateRange(
                    fromDate,
                    toDate,
                    0,
                    10,
                )
            )
            .expectNextMatches { response ->
                response.deadletterTransactions.size == 1 &&
                    response.deadletterTransactions[0].nodoDetails == null &&
                    response.deadletterTransactions[0].nodoStatus == null
            }
            .verifyComplete()

        verify(nodoTechnicalSupportClient).paymentTokenPaymentTokenGet(paymentToken)
    }

    @Test
    fun `getDeadletterTransactionsByDateRange should prefer ecommerce gatewayAuthorizationStatus over npg operationResult`() {
        val fromDate = LocalDate.parse("2025-01-01")
        val toDate = LocalDate.parse("2025-01-02")
        val paymentToken = "paymentToken123"

        val deadLetterEvent =
            DeadLetterEventDto().apply {
                transactionInfo =
                    DeadLetterTransactionInfoDto().apply {
                        transactionId = "transactionIdV2"
                        paymentGateway = "NPG"
                        paymentTokens = listOf(paymentToken)
                    }
            }

        val searchResponse =
            SearchDeadLetterEventResponseDto().apply {
                deadLetterEvents = listOf(deadLetterEvent)
                page =
                    PageInfoDto().apply {
                        current = 0
                        total = 1
                        results = 1
                    }
            }

        val transactionResult =
            TransactionResultDto().apply {
                transactionInfo =
                    TransactionInfoDto().apply {
                        eventStatus = TransactionStatusDto.CLOSED
                        gatewayAuthorizationStatus = "EXECUTED" // valore da ecommerce
                    }
            }

        val searchTransactionResponse =
            SearchTransactionResponseDto().apply { transactions = mutableListOf(transactionResult) }

        whenever(
                ecommerceHelpdeskServiceV1.getDeadletterTransactionsByDateRange(
                    any(),
                    any(),
                    any(),
                    any(),
                )
            )
            .thenReturn(Mono.just(searchResponse))

        whenever(ecommerceHelpdeskServiceV1.searchTransactions("transactionIdV2"))
            .thenReturn(Mono.just(searchTransactionResponse))

        whenever(ecommerceHelpdeskServiceV1.searchNpgOperations("transactionIdV2"))
            .thenReturn(Mono.just(SearchNpgOperationsResponseDto()))

        whenever(nodoTechnicalSupportClient.paymentTokenPaymentTokenGet(paymentToken))
            .thenReturn(Mono.just(PositionPaymentSnapshotDtoDto()))

        StepVerifier.create(
                deadletterTransactionsService.getDeadletterTransactionsByDateRange(
                    fromDate,
                    toDate,
                    0,
                    10,
                )
            )
            .expectNextMatches { response ->
                response.deadletterTransactions[0].gatewayAuthorizationStatus == "EXECUTED"
            }
            .verifyComplete()
    }

    @Test
    fun `getDailyStats should return MonthStatsResponse with elements if they are present`() {

        whenever(calendarStatsRepository.getBetweenDates(any<Int>(), any<Int>()))
            .thenReturn(Flux.just(CalendarStats("2026-07-01", 1, 0, 0, 0)))

        StepVerifier.create(deadletterTransactionsService.getDailyStats(2026, 7))
            .expectNextMatches { it.stats.size == 1 && it.stats[0].finalized == 1 }
            .verifyComplete()
    }

    @Test
    fun `getDailyStats should return MonthStatsResponse with no elements if they are not present`() {

        whenever(calendarStatsRepository.getBetweenDates(any<Int>(), any<Int>()))
            .thenReturn(Flux.empty())

        StepVerifier.create(deadletterTransactionsService.getDailyStats(2026, 7))
            .expectNextMatches { it.stats.isEmpty() }
            .verifyComplete()
    }

    @Test
    fun `updateStats should create daily stats based on transactions passed when no stat exists`() {

        val transactionId = "tid1"
        val creationDate = LocalDate.now().minusDays(1)

        whenever(calendarStatsRepository.findByDate(any<LocalDate>())).thenReturn(Mono.empty())
        whenever(calendarStatsRepository.save(any<CalendarStats>())).thenAnswer {
            Mono.just(it.getArgument<Mono<CalendarStats>>(0))
        }

        StepVerifier.create(
                deadletterTransactionsService.updateStats(
                    transactionId,
                    creationDate,
                    Mono.just(Optional.empty()),
                    Mono.just(ActionType("notFinal", ActionType.Type.NOT_FINAL)),
                )
            )
            .thenConsumeWhile {
                it.notFinalized == 1 && it.finalized == 0 && it.notAnalyzed == null
            }
            .verifyComplete()

        StepVerifier.create(
                deadletterTransactionsService.updateStats(
                    transactionId,
                    creationDate,
                    Mono.just(Optional.empty()),
                    Mono.just(ActionType("final", ActionType.Type.FINAL)),
                )
            )
            .thenConsumeWhile {
                it.notFinalized == 0 && it.finalized == 1 && it.notAnalyzed == null
            }
            .verifyComplete()
    }

    @Test
    fun `transition should be idempotent when action does not change`() {
        val stats = CalendarStats("2026-09-10", 1, 0, null, 1)

        val updated = stats.transition(ActionType.Type.FINAL, ActionType.Type.FINAL)

        assertEquals(stats, updated)
    }

    @Test
    fun `updateStats should update daily stats based on transactions passed when previous action exists`() {

        val mockStats = CalendarStats(LocalDate.now().toString(), 1, 2, 3, 1)

        whenever(calendarStatsRepository.findByDate(any<LocalDate>()))
            .thenReturn(Mono.just(mockStats))
        whenever(calendarStatsRepository.save(any<CalendarStats>())).thenAnswer {
            Mono.just(it.getArgument<Mono<CalendarStats>>(0))
        }

        StepVerifier.create(
                deadletterTransactionsService.updateStats(
                    "test1",
                    LocalDate.now(),
                    Mono.just(Optional.of(ActionType("notFinal", ActionType.Type.NOT_FINAL))),
                    Mono.just(ActionType("final", ActionType.Type.FINAL)),
                )
            )
            .thenConsumeWhile {
                it.notFinalized == mockStats.notFinalized - 1 &&
                    it.finalized == mockStats.finalized + 1 &&
                    it.notAnalyzed == mockStats.notAnalyzed
            }
            .verifyComplete()

        StepVerifier.create(
                deadletterTransactionsService.updateStats(
                    "test1",
                    LocalDate.now(),
                    Mono.just(Optional.of(ActionType("final", ActionType.Type.FINAL))),
                    Mono.just(ActionType("notFinal", ActionType.Type.NOT_FINAL)),
                )
            )
            .thenConsumeWhile {
                it.notFinalized == mockStats.notFinalized + 1 &&
                    it.finalized == mockStats.finalized - 1 &&
                    it.notAnalyzed == mockStats.notAnalyzed
            }
            .verifyComplete()

        StepVerifier.create(
                deadletterTransactionsService.updateStats(
                    "test1",
                    LocalDate.now(),
                    Mono.just(Optional.empty()),
                    Mono.just(ActionType("notFinal", ActionType.Type.NOT_FINAL)),
                )
            )
            .thenConsumeWhile {
                it.notFinalized == mockStats.notFinalized + 1 &&
                    it.finalized == mockStats.finalized &&
                    it.notAnalyzed == mockStats.notAnalyzed?.minus(1)
            }
            .verifyComplete()

        StepVerifier.create(
                deadletterTransactionsService.updateStats(
                    "test1",
                    LocalDate.now(),
                    Mono.just(Optional.empty()),
                    Mono.just(ActionType("final", ActionType.Type.FINAL)),
                )
            )
            .thenConsumeWhile {
                it.notFinalized == mockStats.notFinalized &&
                    it.finalized == mockStats.finalized + 1 &&
                    it.notAnalyzed == mockStats.notAnalyzed?.minus(1)
            }
            .verifyComplete()
    }

    @Test
    fun `updateHistoricStats create or update daily stats based on the date range`() {

        val from = LocalDate.parse("2026-08-28")
        val to = LocalDate.parse("2026-08-31")
        val spyService = Mockito.spy(deadletterTransactionsService)

        Mockito.doReturn(
                Mono.just(
                    ListDeadletterTransactions200ResponseDtoV2().apply {
                        deadletterTransactions =
                            listOf(
                                DeadletterTransactionDto().apply {
                                    transactionId = "transactionId1"
                                    insertionDate = OffsetDateTime.parse("2026-08-29T00:00:00Z")
                                },
                                DeadletterTransactionDto().apply {
                                    transactionId = "transactionId2"
                                    insertionDate = OffsetDateTime.parse("2026-08-30T00:00:00Z")
                                },
                                DeadletterTransactionDto().apply {
                                    transactionId = "transactionId3"
                                    insertionDate = OffsetDateTime.parse("2026-08-30T00:00:00Z")
                                },
                            )
                    }
                )
            )
            .`when`(spyService)
            .getDeadletterTransactionsByDateRange(any<LocalDate>(), any<LocalDate>(), any(), any())

        whenever(
                deadletterTransactionActionRepository.findFirstByTransactionIdOrderByTimestampDesc(
                    any()
                )
            )
            .thenReturn(
                Mono.just(
                    Action(
                        UUID.randomUUID().toString(),
                        "testId1",
                        "userIdTest",
                        ActionType("test", ActionType.Type.FINAL),
                        Instant.now(),
                    )
                )
            )
            .thenReturn(
                Mono.just(
                    Action(
                        UUID.randomUUID().toString(),
                        "testId2",
                        "userIdTest",
                        ActionType("testNot", ActionType.Type.NOT_FINAL),
                        Instant.now(),
                    )
                )
            )
            .thenReturn(Mono.empty())

        whenever(calendarStatsRepository.saveAll(any<Iterable<CalendarStats>>())).thenAnswer {
            Flux.fromIterable(it.getArgument<Iterable<CalendarStats>>(0))
        }

        StepVerifier.create(spyService.updateHistoricStats(from, to))
            .expectNextMatches {
                val firstElem = it.stats.find { v -> v.date == LocalDate.parse("2026-08-28") }!!
                val secondElem = it.stats.find { v -> v.date == LocalDate.parse("2026-08-29") }!!
                val thirdElem = it.stats.find { v -> v.date == LocalDate.parse("2026-08-30") }!!
                it.stats.size == 4 &&
                    firstElem.finalized == 0 &&
                    firstElem.notFinalized == 0 &&
                    firstElem.notAnalyzed.get() == 0 &&
                    secondElem.finalized == 1 &&
                    secondElem.notFinalized == 0 &&
                    secondElem.notAnalyzed.get() == 0 &&
                    thirdElem.finalized == 0 &&
                    thirdElem.notFinalized == 1 &&
                    thirdElem.notAnalyzed.get() == 1
            }
            .verifyComplete()
    }
}
