package it.pagopa.ecommerce.watchdog.deadletter.services

import com.fasterxml.jackson.databind.ObjectMapper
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
import it.pagopa.ecommerce.watchdog.deadletter.utils.ObfuscationUtils.obfuscateEmail
import it.pagopa.generated.ecommerce.helpdesk.model.DeadLetterEventDto as DeadLetterEventDtoV2
import it.pagopa.generated.ecommerce.helpdesk.model.DeadLetterEventDto
import it.pagopa.generated.ecommerce.helpdesk.model.SearchNpgOperationsResponseDto as SearchNpgOperationsResponseDtoV2
import it.pagopa.generated.ecommerce.helpdesk.model.SearchNpgOperationsResponseDto
import it.pagopa.generated.ecommerce.helpdesk.model.TransactionResultDto as TransactionResultDtoV2
import it.pagopa.generated.ecommerce.helpdesk.model.TransactionResultDto
import it.pagopa.generated.ecommerce.helpdesk.model.UserInfoDto
import it.pagopa.generated.ecommerce.watchdog.deadletter.v1.model.*
import it.pagopa.generated.ecommerce.watchdog.deadletter.v1.model.ListDeadletterTransactions200ResponseDto as ListDeadletterTransactions200ResponseDtoV1
import it.pagopa.generated.ecommerce.watchdog.deadletter.v2.model.ActionTypeDto
import it.pagopa.generated.ecommerce.watchdog.deadletter.v2.model.DeadletterTransactionActionDto
import it.pagopa.generated.ecommerce.watchdog.deadletter.v2.model.DeadletterTransactionActionsRequestDto
import it.pagopa.generated.ecommerce.watchdog.deadletter.v2.model.DeadletterTransactionDto as DeadletterTransactionDtoV2
import it.pagopa.generated.ecommerce.watchdog.deadletter.v2.model.DeadletterTransactionWithActionsDto
import it.pagopa.generated.ecommerce.watchdog.deadletter.v2.model.DeadletterTransactionsWithActionsResponseDto
import it.pagopa.generated.ecommerce.watchdog.deadletter.v2.model.ListDeadletterTransactions200ResponseDto as ListDeadletterTransactions200ResponseDtoV2
import it.pagopa.generated.ecommerce.watchdog.deadletter.v2.model.PageInfoDto as PageInfoDtoV2
import it.pagopa.generated.nodo.support.model.PositionPaymentSnapshotDtoDto
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.*
import kotlin.jvm.optionals.getOrNull
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.dao.DuplicateKeyException
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClientResponseException
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import reactor.kotlin.core.publisher.switchIfEmpty
import reactor.kotlin.core.publisher.toFlux
import reactor.kotlin.core.publisher.toMono
import reactor.kotlin.core.util.function.component1
import reactor.kotlin.core.util.function.component2
import reactor.kotlin.core.util.function.component3
import reactor.util.retry.Retry

@Service
class DeadletterTransactionsService(
    private val ecommerceHelpdeskServiceV1: EcommerceHelpdeskServiceClient,
    private val nodoTechnicalSupportClient: NodoTechnicalSupportClient,
    private val deadletterTransactionActionRepository: DeadletterTransactionActionRepository,
    private val deadletterTransactionNoteRepository: DeadletterTransactionNoteRepository,
    private val calendarStatsRepository: CalendarStatsRepository,
    @Autowired val actionTypeConfig: ActionTypeConfig,
    @Value("\${note.numlimit}") private val noteNumLimitConfig: Long,
    @Value("\${note.update.limittime.minutes}") private val noteUpdateLimitTime: Long,
    @Value("\${note.delete.limittime.minutes}") private val noteDeleteLimitTime: Long,
) {

    private val logger = LoggerFactory.getLogger(javaClass)
    private val objectMapper = ObjectMapper()

    fun getDeadletterTransactions(
        date: LocalDate,
        pageNumber: Int,
        pageSize: Int,
    ): Mono<ListDeadletterTransactions200ResponseDtoV1> {
        return ecommerceHelpdeskServiceV1
            .getDeadletterTransactionsByFilter(date, pageSize, pageNumber)
            .onErrorResume { error ->
                logger.error(
                    "Error retrieving deadletter transactions for date [{}]: [{}]",
                    date,
                    error.message,
                    error,
                )
                // No transaction found return an empty Mono
                Mono.empty()
            }
            .flatMap { response ->
                val deadLetterEvents = response.deadLetterEvents
                val pageInfo = response.page
                val size = deadLetterEvents.size
                logger.info("Retrieved [{}] deadletter transactions.", size)

                Flux.fromIterable(deadLetterEvents)
                    .flatMap { deadLetterEvent ->
                        val transactionId = deadLetterEvent.transactionInfo?.transactionId
                        val paymentGateway = deadLetterEvent.transactionInfo?.paymentGateway

                        if (transactionId != null) {
                            val ecommerceDetailsMono: Mono<TransactionResultDto?> =
                                ecommerceHelpdeskServiceV1
                                    .searchTransactions(transactionId)
                                    .map { it.transactions.firstOrNull() }
                                    .onErrorResume { e ->
                                        logger.error(
                                            "Error retrieving eCommerce details for transactionId [{}]: [{}]",
                                            transactionId,
                                            e.message,
                                        )
                                        Mono.empty()
                                    }

                            val npgDetailsMono: Mono<SearchNpgOperationsResponseDto?> =
                                if (paymentGateway == "NPG") {
                                    ecommerceHelpdeskServiceV1
                                        .searchNpgOperations(transactionId)
                                        .onErrorResume { e ->
                                            logger.error(
                                                "Error retrieving NPG details for transactionId [{}]: [{}]",
                                                transactionId,
                                                e.message,
                                            )
                                            Mono.justOrEmpty(null)
                                        }
                                } else {
                                    Mono.justOrEmpty<SearchNpgOperationsResponseDto?>(null)
                                }

                            Mono.zip(ecommerceDetailsMono, npgDetailsMono).flatMap { tuple ->
                                val ecommerceDetails = tuple.t1
                                val npgDetails = tuple.t2
                                // val rptId =
                                //     ecommerceDetails.paymentInfo.details?.firstOrNull()?.rptId
                                // val creationDate = ecommerceDetails.transactionInfo.creationDate
                                // TODO Disable Nodo helpdesk waiting new api PIDM-1117
                                val nodoDetailsMono: Mono<PositionPaymentSnapshotDtoDto> =
                                    Mono.empty()
                                /*
                                val nodoDetailsMono: Mono<TransactionResponseDto?> =
                                    if (rptId != null && creationDate != null) {
                                        val organizationFiscalCode = rptId.substring(0, 11)
                                        val noticeNumber = rptId.substring(11)
                                        val dateFrom =
                                            convertTimestampToLocalDate(creationDate.toString())
                                        val dateTo = dateFrom

                                        nodoTechnicalSupportClient
                                            .searchNodoGivenNoticeNumberAndFiscalCode(
                                                noticeNumber,
                                                organizationFiscalCode,
                                                dateFrom,
                                                dateTo,
                                            )
                                            .onErrorResume { e ->
                                                logger.error(
                                                    "Error retrieving Nodo details for transactionId [{}]: [{}]",
                                                    transactionId,
                                                    e.message,
                                                )
                                                Mono.empty()
                                            }
                                    } else {
                                        Mono.empty()
                                    }
                                */
                                nodoDetailsMono
                                    .map {
                                        buildDeadletterTransactionDto(
                                            deadLetterEvent,
                                            ecommerceDetails,
                                            npgDetails,
                                            it,
                                        )
                                    }
                                    .switchIfEmpty {
                                        Mono.just(
                                            buildDeadletterTransactionDto(
                                                deadLetterEvent,
                                                ecommerceDetails,
                                                npgDetails,
                                                null,
                                            )
                                        )
                                    }
                            }
                        } else {
                            Mono.just(
                                buildDeadletterTransactionDto(deadLetterEvent, null, null, null)
                            )
                        }
                    }
                    .collectList()
                    .map { enrichedDeadletterTransactions ->
                        ListDeadletterTransactions200ResponseDtoV1(
                            enrichedDeadletterTransactions,
                            PageInfoDto(pageInfo.current, pageInfo.total, pageInfo.results),
                        )
                    }
            }
            .switchIfEmpty(
                Mono.fromCallable {
                    logger.warn("No deadletter transactions found for date [{}]", date)
                    ListDeadletterTransactions200ResponseDtoV1(ArrayList(), PageInfoDto(0, 0, 0))
                }
            )
            .onErrorMap { ex ->
                logger.error(
                    "Error retrieving deadletter transactions for date [{}]: [{}]",
                    date,
                    ex.message,
                    ex,
                )
                ex
            }
    }

    fun getDeadletterTransactionsByDateRange(
        fromDate: LocalDate,
        toDate: LocalDate,
        pageNumber: Int,
        pageSize: Int,
    ): Mono<ListDeadletterTransactions200ResponseDtoV2> =
        fetchDeadletterTransactionsByDateRange(
            fromDate,
            toDate,
            pageNumber,
            pageSize,
            emptyOnHelpdeskError = true,
        )

    /**
     * @param emptyOnHelpdeskError when true an error retrieving the deadletter transactions list
     *   from helpdesk is logged and an empty page is returned. When false, no results (404) still
     *   gives an empty page, an invalid range (400) gives [InvalidDateRangeException] and any other
     *   error is propagated
     */
    private fun fetchDeadletterTransactionsByDateRange(
        fromDate: LocalDate,
        toDate: LocalDate,
        pageNumber: Int,
        pageSize: Int,
        emptyOnHelpdeskError: Boolean,
    ): Mono<ListDeadletterTransactions200ResponseDtoV2> {
        return ecommerceHelpdeskServiceV1
            .getDeadletterTransactionsByDateRange(fromDate, toDate, pageSize, pageNumber)
            .onErrorResume { error ->
                handleHelpdeskListError(error, fromDate, toDate, emptyOnHelpdeskError)
            }
            .flatMap { response ->
                val deadLetterEvents = response.deadLetterEvents
                val pageInfo = response.page
                val size = deadLetterEvents.size

                logger.info(
                    "Retrieved [{}] deadletter transactions for range date [{},{}]:",
                    size,
                    fromDate,
                    toDate,
                )

                Flux.fromIterable(deadLetterEvents)
                    .flatMap { deadLetterEvent ->
                        val transactionId = deadLetterEvent.transactionInfo?.transactionId
                        val paymentGateway = deadLetterEvent.transactionInfo?.paymentGateway
                        val firstPaymentToken =
                            deadLetterEvent.transactionInfo?.paymentTokens?.firstOrNull()

                        if (transactionId != null) {

                            val ecommerceDetailsMono: Mono<Optional<TransactionResultDto>> =
                                ecommerceHelpdeskServiceV1
                                    .searchTransactions(transactionId)
                                    .map { Optional.ofNullable(it.transactions.firstOrNull()) }
                                    .onErrorResume { e ->
                                        logger.error(
                                            "Error retrieving eCommerce details by transactionId [{}]: [{}]",
                                            transactionId,
                                            e.message,
                                        )
                                        Mono.just(Optional.empty())
                                    }
                                    .defaultIfEmpty(Optional.empty())

                            val npgDetailsMono: Mono<Optional<SearchNpgOperationsResponseDto>> =
                                if (paymentGateway == "NPG") {
                                    ecommerceHelpdeskServiceV1
                                        .searchNpgOperations(transactionId)
                                        .map { Optional.ofNullable(it) }
                                        .onErrorResume { e ->
                                            logger.error(
                                                "Error retrieving NPG details by transactionId [{}]: [{}]",
                                                transactionId,
                                                e.message,
                                            )
                                            Mono.just(Optional.empty())
                                        }
                                        .defaultIfEmpty(Optional.empty())
                                } else {
                                    Mono.just(Optional.empty())
                                }

                            val nodoDetailsMono: Mono<Optional<PositionPaymentSnapshotDtoDto>> =
                                if (firstPaymentToken != null) {
                                    nodoTechnicalSupportClient
                                        .paymentTokenPaymentTokenGet(firstPaymentToken)
                                        .map { Optional.ofNullable(it) }
                                        .onErrorResume { e ->
                                            logger.error(
                                                "Error retrieving Nodo details by paymentToken [{}]: [{}]",
                                                firstPaymentToken,
                                                e.message,
                                            )
                                            Mono.just(Optional.empty())
                                        }
                                        .defaultIfEmpty(Optional.empty())
                                } else {
                                    Mono.just(Optional.empty())
                                }

                            Mono.zip(ecommerceDetailsMono, npgDetailsMono, nodoDetailsMono).map {
                                (ecommerceOpt, npgOpt, nodoOpt) ->
                                buildDeadletterTransactionDtoV2(
                                    deadLetterEvent,
                                    ecommerceOpt.orElse(null),
                                    npgOpt.orElse(null),
                                    nodoOpt.orElse(null),
                                )
                            }
                        } else {
                            Mono.just(
                                buildDeadletterTransactionDtoV2(deadLetterEvent, null, null, null)
                            )
                        }
                    }
                    .collectList()
                    .map { enrichedDeadletterTransactions ->
                        ListDeadletterTransactions200ResponseDtoV2(
                            enrichedDeadletterTransactions,
                            PageInfoDtoV2(pageInfo.current, pageInfo.total, pageInfo.results),
                        )
                    }
            }
            .switchIfEmpty(
                Mono.fromCallable {
                    logger.warn(
                        "No deadletter transactions found for date range [{},{}]",
                        fromDate,
                        toDate,
                    )
                    ListDeadletterTransactions200ResponseDtoV2(ArrayList(), PageInfoDtoV2(0, 0, 0))
                }
            )
            .onErrorMap { ex ->
                logger.error(
                    "Error retrieving deadletter transactions for date range [{},{}]: [{}]",
                    fromDate,
                    toDate,
                    ex.message,
                    ex,
                )
                ex
            }
    }

    private fun helpdeskErrorDetail(e: WebClientResponseException): String =
        runCatching { objectMapper.readTree(e.responseBodyAsString).path("detail").asText("") }
            .getOrNull()
            ?.takeIf { it.isNotBlank() } ?: "Invalid date range"

    private fun <T> handleHelpdeskListError(
        error: Throwable,
        fromDate: LocalDate,
        toDate: LocalDate,
        emptyOnHelpdeskError: Boolean,
    ): Mono<T> {
        logger.error(
            "Error retrieving deadletter transactions for range date [{},{}]: [{}]",
            fromDate,
            toDate,
            error.message,
            error,
        )
        return when {
            emptyOnHelpdeskError -> Mono.empty()
            // helpdesk answers 404 when no deadletter event is found in the range
            error is WebClientResponseException.NotFound -> Mono.empty()
            // helpdesk answers 400 for an invalid range (e.g. longer than 7 days)
            error is WebClientResponseException.BadRequest ->
                Mono.error(InvalidDateRangeException(helpdeskErrorDetail(error)))
            else -> Mono.error(error)
        }
    }

    private fun buildDeadletterTransactionDto(
        deadLetterEvent: DeadLetterEventDto,
        ecommerceDetails: TransactionResultDto?,
        npgDetails: SearchNpgOperationsResponseDto?,
        nodoDetails: PositionPaymentSnapshotDtoDto?,
    ): DeadletterTransactionDto {
        val info = deadLetterEvent.transactionInfo
        val ecommerceStatus = ecommerceDetails?.transactionInfo?.eventStatus.toString()
        val gatewayAuthorizationStatus =
            ecommerceDetails?.transactionInfo?.gatewayAuthorizationStatus.toString()

        val paymentToken = info?.paymentTokens?.firstOrNull() ?: "N/A"

        // TO DO: review obfuscatedEmail to avoid side effect
        val userInfo: UserInfoDto? = ecommerceDetails?.userInfo
        if (userInfo != null && userInfo.notificationEmail != null) {
            val obfuscatedEmail: String? = obfuscateEmail(userInfo.notificationEmail)
            userInfo.notificationEmail(obfuscatedEmail)
            ecommerceDetails.userInfo(userInfo)
        }

        return DeadletterTransactionDto().apply {
            transactionId = info?.transactionId ?: "N/A"
            insertionDate = deadLetterEvent.timestamp
            paymentToken(paymentToken)
            paymentMethodName = info?.paymentMethodName ?: "N/A"
            pspId = info?.pspId ?: "N/A"
            eCommerceStatus(ecommerceStatus)
            gatewayAuthorizationStatus(gatewayAuthorizationStatus)
            paymentEndToEndId = info?.details?.paymentEndToEndId
            operationId = info?.details?.operationId
            deadletterTransactionDetails = deadLetterEvent
            eCommerceDetails(ecommerceDetails)
            npgDetails(npgDetails)
            nodoDetails(nodoDetails)
        }
    }

    private fun buildDeadletterTransactionDtoV2(
        deadLetterEvent: DeadLetterEventDtoV2,
        ecommerceDetails: TransactionResultDtoV2?,
        npgDetails: SearchNpgOperationsResponseDtoV2?,
        nodoDetails: PositionPaymentSnapshotDtoDto?,
    ): DeadletterTransactionDtoV2 {
        val info = deadLetterEvent.transactionInfo
        val ecommerceStatus = ecommerceDetails?.transactionInfo?.eventStatus.toString()

        val ecommerceDetailsGatewayAuthorizationStatus =
            ecommerceDetails?.transactionInfo?.gatewayAuthorizationStatus

        val npgDetailsOperationResult =
            npgDetails
                ?.operations
                ?.maxByOrNull { it.operationTime.orEmpty() }
                ?.operationResult
                ?.toString()

        val gatewayAuthorizationStatus =
            npgDetailsOperationResult ?: ecommerceDetailsGatewayAuthorizationStatus

        val nodoStatus = nodoDetails?.status

        val paymentToken = info?.paymentTokens?.firstOrNull() ?: "N/A"

        // TO DO: review obfuscatedEmail to avoid side effect
        val userInfo: UserInfoDto? = ecommerceDetails?.userInfo
        if (userInfo != null && userInfo.notificationEmail != null) {
            val obfuscatedEmail: String? = obfuscateEmail(userInfo.notificationEmail)
            userInfo.notificationEmail(obfuscatedEmail)
            ecommerceDetails.userInfo(userInfo)
        }

        return DeadletterTransactionDtoV2().apply {
            transactionId = info?.transactionId ?: "N/A"
            insertionDate = deadLetterEvent.timestamp
            paymentToken(paymentToken)
            paymentMethodName = info?.paymentMethodName ?: "N/A"
            pspId = info?.pspId ?: "N/A"
            eCommerceStatus(ecommerceStatus)
            gatewayAuthorizationStatus(gatewayAuthorizationStatus)
            nodoStatus(nodoStatus)
            paymentEndToEndId = info?.details?.paymentEndToEndId
            operationId = info?.details?.operationId
            deadletterTransactionDetails = deadLetterEvent
            eCommerceDetails(ecommerceDetails)
            npgDetails(npgDetails)
            nodoDetails(nodoDetails)
        }
    }

    fun convertTimestampToLocalDate(timestamp: String): LocalDate {
        try {
            return LocalDate.parse(timestamp.substringBefore("T"))
        } catch (e: DateTimeParseException) {
            println("Error parsing date: $e")
            throw e
        }
    }

    fun addActionToDeadletterTransaction(
        transactionId: String,
        userId: String,
        actionValue: String,
    ): Mono<Action> {

        val actionType: ActionType? = actionTypeConfig.types.find { actionValue in it.value }
        return if (actionType == null) Mono.error(InvalidActionValue())
        else
            ecommerceHelpdeskServiceV1
                .searchTransactions(transactionId)
                .map { it?.transactions?.firstOrNull() }
                .flatMap { t ->
                    val creationDate = t?.transactionInfo?.creationDate?.toLocalDate()
                    deadletterTransactionActionRepository
                        .save(newAction(transactionId, userId, actionType))
                        .flatMap { saved ->
                            if (creationDate == null) {
                                Mono.just(saved)
                            } else {
                                // The previous action is derived from the saved one, so
                                // concurrent requests form a chain of transitions.
                                updateStats(
                                        transactionId,
                                        creationDate,
                                        findPreviousAction(saved),
                                        Mono.just(saved.action),
                                    )
                                    .thenReturn(saved)
                            }
                        }
                }
                .switchIfEmpty(Mono.error(InvalidTransactionId()))
    }

    private fun newAction(transactionId: String, userId: String, actionType: ActionType) =
        Action(
            id = UUID.randomUUID().toString(),
            transactionId = transactionId,
            userId = userId,
            action = actionType,
            timestamp = Instant.now().truncatedTo(ChronoUnit.MILLIS),
        )

    private fun findPreviousAction(saved: Action): Mono<Optional<ActionType>> =
        deadletterTransactionActionRepository
            .findFirstByTransactionIdAndIdNotAndTimestampLessThanOrderByTimestampDesc(
                saved.transactionId,
                saved.id,
                saved.timestamp,
            )
            .map { it.action }
            .singleOptional()

    fun addActionToDeadletterTransactions(
        input: DeadletterTransactionsActionInputDto,
        userId: String,
    ): Mono<List<Action>> {

        val actionType: ActionType =
            actionTypeConfig.types.find { input.value == it.value }
                ?: return Mono.error(InvalidActionValue())

        val transactionIds = input.transactionIds.distinct()

        /*
         * 1. Resolve (in parallel, bounded) the creation date of every transaction. No write is
         *    performed here, so an invalid transaction id makes the whole request fail without
         *    leaving partial data.
         * 2. Save the new actions (in parallel, bounded, preserving input order) and derive the
         *    previous action from the saved one (the action immediately preceding it in the
         *    history), so concurrent requests on the same transaction form a chain of
         *    transitions and are never counted twice.
         * 3. Update calendar stats grouping transitions by day: exactly one read-modify-write
         *    per day document, days processed in parallel (different documents never
         *    conflict). Conflicts with concurrent requests are handled with a retry.
         */
        return Flux.fromIterable(transactionIds)
            .flatMapSequential({ tId -> resolvePendingAction(tId) }, BULK_CONCURRENCY)
            .collectList()
            .flatMap { pendingActions ->
                Flux.fromIterable(pendingActions)
                    .flatMapSequential(
                        { pending ->
                            deadletterTransactionActionRepository
                                .save(newAction(pending.transactionId, userId, actionType))
                                .flatMap<Result<Pair<Action, AccountedTransition?>>> { saved ->
                                    if (pending.creationDate == null) {
                                        Mono.just(Result.success(saved to null))
                                    } else {
                                        findPreviousAction(saved).map {
                                            Result.success(
                                                saved to
                                                    AccountedTransition(
                                                        pending.creationDate,
                                                        it.getOrNull(),
                                                    )
                                            )
                                        }
                                    }
                                }
                                .onErrorResume { Mono.just(Result.failure(it)) }
                        },
                        BULK_CONCURRENCY,
                    )
                    .collectList()
                    .flatMap { results ->
                        // Stats are always updated for the actions actually persisted, even if
                        // some other save failed, so that stored actions are never left
                        // unaccounted for.
                        val saved = results.mapNotNull { it.getOrNull() }
                        val firstFailure = results.firstNotNullOfOrNull { it.exceptionOrNull() }
                        updateStatsByDay(saved.mapNotNull { it.second }, actionType)
                            .then(
                                if (firstFailure != null) Mono.error(firstFailure)
                                else Mono.just(saved.map { it.first })
                            )
                    }
            }
    }

    private data class PendingAction(val transactionId: String, val creationDate: LocalDate?)

    private data class AccountedTransition(
        val creationDate: LocalDate,
        val previousAction: ActionType?,
    )

    private fun resolvePendingAction(transactionId: String): Mono<PendingAction> =
        ecommerceHelpdeskServiceV1
            .searchTransactions(transactionId)
            .switchIfEmpty(Mono.error(InvalidTransactionId()))
            .map { response ->
                PendingAction(
                    transactionId,
                    response.transactions
                        ?.firstOrNull()
                        ?.transactionInfo
                        ?.creationDate
                        ?.toLocalDate(),
                )
            }

    private fun updateStatsByDay(
        transitions: List<AccountedTransition>,
        newAction: ActionType,
    ): Mono<Void> =
        Flux.fromIterable(transitions.groupBy({ it.creationDate }, { it.previousAction }).entries)
            .flatMap(
                { (date, previousActions) ->
                    applyStatsTransitions(date, previousActions.map { it to newAction })
                },
                BULK_CONCURRENCY,
            )
            .then()

    /**
     * Applies all the given (previous -> new) transitions to the stats document of the given day
     * with a single read-modify-write. On concurrent modification (optimistic lock failure or
     * concurrent first insert) the whole operation is retried, re-reading the document.
     */
    private fun applyStatsTransitions(
        date: LocalDate,
        transitions: List<Pair<ActionType?, ActionType>>,
    ): Mono<CalendarStats> =
        Mono.defer {
                calendarStatsRepository
                    .findByDate(date)
                    .singleOptional()
                    .map { current ->
                        transitions.fold(current.getOrNull()) { stats, (previous, next) ->
                            stats?.transition(previous?.type, next.type)
                                ?: CalendarStats.createFrom(next, date)
                        }!!
                    }
                    .flatMap { calendarStatsRepository.save(it) }
            }
            .retryWhen(
                Retry.backoff(STATS_MAX_RETRIES, STATS_RETRY_MIN_BACKOFF)
                    .jitter(0.5)
                    .filter {
                        it is OptimisticLockingFailureException || it is DuplicateKeyException
                    }
                    .doBeforeRetry {
                        logger.warn(
                            "Concurrent update of calendar stats for [{}], retry #{}",
                            date,
                            it.totalRetries() + 1,
                        )
                    }
                    .onRetryExhaustedThrow { _, signal -> signal.failure() }
            )

    companion object {
        private const val BULK_CONCURRENCY = 16
        private const val STATS_MAX_RETRIES = 5L
        private val STATS_RETRY_MIN_BACKOFF: Duration = Duration.ofMillis(50)
    }

    fun listActionsForDeadletterTransaction(transactionId: String, userId: String): Flux<Action> {
        logger.info(
            "Retrieving actions for deadletter transaction with ID: [{}] requested by user: [{}]",
            transactionId,
            userId,
        )
        return deadletterTransactionActionRepository.findByTransactionId(transactionId)
    }

    fun addNoteToDeadLetterTransaction(
        noteText: String,
        userId: String,
        transactionId: String,
    ): Mono<NoteDto> {
        /*
           Check the number of notes associate to the transactionId, if it less than the limit, the note can be save
        */
        return deadletterTransactionNoteRepository.countByTransactionId(transactionId).flatMap {
            noteNumb ->
            if (noteNumb < noteNumLimitConfig) {
                /*
                   Create a new note and save it on the db
                */
                val newNote =
                    Note(
                        id = UUID.randomUUID().toString(),
                        text = noteText,
                        transactionId = transactionId,
                        userId = userId,
                        createdAt = Instant.now(),
                        updatedAt = Instant.now(),
                    )

                deadletterTransactionNoteRepository
                    .save(newNote)
                    .flatMap { newNote ->
                        logger.info("Note [{}] added.", newNote.id)
                        Mono.just(
                            NoteDto(
                                newNote.text,
                                newNote.id,
                                newNote.transactionId,
                                newNote.createdAt.atOffset(ZoneOffset.UTC),
                                newNote.updatedAt.atOffset(ZoneOffset.UTC),
                                newNote.userId,
                            )
                        )
                    }
                    .switchIfEmpty(Mono.error(InvalidTransactionId()))
            } else {
                Mono.error(NotesLimitException())
            }
        }
    }

    fun addNoteToDeadLetterTransactions(
        noteText: String,
        userId: String,
        transactionIds: List<String>,
    ): Flux<NoteDto> {
        return transactionIds
            .map { id ->
                deadletterTransactionNoteRepository
                    .countByTransactionId(id)
                    .filter { noteNum -> noteNum < noteNumLimitConfig }
                    .switchIfEmpty { Mono.error(NotesLimitException()) }
                    .map {
                        Note(
                            id = UUID.randomUUID().toString(),
                            text = noteText,
                            transactionId = id,
                            userId = userId,
                            createdAt = Instant.now(),
                            updatedAt = Instant.now(),
                        )
                    }
                    .flatMap { deadletterTransactionNoteRepository.save(it) }
                    .switchIfEmpty { Mono.error(InvalidTransactionId()) }
                    .map {
                        NoteDto(
                            it.text,
                            it.id,
                            it.transactionId,
                            it.createdAt.atOffset(ZoneOffset.UTC),
                            it.updatedAt.atOffset(ZoneOffset.UTC),
                            it.userId,
                        )
                    }
            }
            .let { Flux.concat(it) }
    }

    fun getAllNotesByTransactionIdList(transactionIdList: List<String>): Flux<TransactionNotesDto> {
        return deadletterTransactionNoteRepository
            .findAllByTransactionIdIn(transactionIdList)
            .groupBy { it.transactionId }
            .flatMap { groupedFlux ->
                groupedFlux.collectList().map { notes ->
                    var noteDtoList =
                        notes.map { note ->
                            NoteDto(
                                note.text,
                                note.id,
                                note.transactionId,
                                note.createdAt.atOffset(ZoneOffset.UTC),
                                note.updatedAt.atOffset(ZoneOffset.UTC),
                                note.userId,
                            )
                        }
                    // Order the list in chronological order based on creationDate
                    noteDtoList = noteDtoList.sortedBy { it.createdAt }
                    TransactionNotesDto(groupedFlux.key(), noteDtoList)
                }
            }
    }

    fun listActionsForDeadletterTransactions(
        deadletterTransactionActionsRequestDto: DeadletterTransactionActionsRequestDto
    ): Flux<List<DeadletterTransactionActionDto>> {
        return deadletterTransactionActionRepository
            .findAllByTransactionIdIn(deadletterTransactionActionsRequestDto.transactionIds)
            .groupBy { it.transactionId }
            .flatMap { groupedFlux ->
                groupedFlux.collectList().map { actions ->
                    actions
                        .map {
                            DeadletterTransactionActionDto(
                                it.id,
                                it.transactionId,
                                it.userId,
                                it.action.toDto<ActionTypeDto>(),
                                it.timestamp.atOffset(ZoneOffset.UTC),
                            )
                        }
                        .sortedBy { it.timestamp }
                }
            }
    }

    /**
     * Retrieves the deadletter transactions of the given date range, each one enriched with the
     * actions taken on it. Unlike [getDeadletterTransactionsByDateRange], helpdesk errors are not
     * hidden: no results (404) gives an empty list, an invalid range (400) gives
     * [InvalidDateRangeException], any other error is propagated.
     */
    fun getDeadletterTransactionsWithActionsByDateRange(
        fromDate: LocalDate,
        toDate: LocalDate,
        pageNumber: Int,
        pageSize: Int,
    ): Mono<DeadletterTransactionsWithActionsResponseDto> =
        fetchDeadletterTransactionsByDateRange(
                fromDate,
                toDate,
                pageNumber,
                pageSize,
                emptyOnHelpdeskError = false,
            )
            .flatMap { response ->
                val transactionIds = response.deadletterTransactions.map { tx -> tx.transactionId }
                if (transactionIds.isEmpty()) {
                    return@flatMap Mono.just(
                        DeadletterTransactionsWithActionsResponseDto(ArrayList(), response.page)
                    )
                }
                listActionsForDeadletterTransactions(
                        DeadletterTransactionActionsRequestDto(transactionIds)
                    )
                    .collectList()
                    .map { actionsLists ->
                        val actionsByTransactionId =
                            actionsLists.flatten().groupBy { action -> action.transactionId }
                        DeadletterTransactionsWithActionsResponseDto(
                            response.deadletterTransactions.map { tx ->
                                toTransactionWithActions(
                                    tx,
                                    // ArrayList instead of emptyList(): Jackson cannot
                                    // introspect kotlin.collections.EmptyList in native image
                                    actionsByTransactionId[tx.transactionId] ?: ArrayList(),
                                )
                            },
                            response.page,
                        )
                    }
            }

    private fun toTransactionWithActions(
        tx: DeadletterTransactionDtoV2,
        actions: List<DeadletterTransactionActionDto>,
    ): DeadletterTransactionWithActionsDto =
        DeadletterTransactionWithActionsDto(
                tx.transactionId,
                tx.insertionDate,
                tx.paymentToken,
                tx.paymentMethodName,
                tx.pspId,
                tx.geteCommerceStatus(),
                tx.deadletterTransactionDetails as DeadLetterEventDto,
                actions,
            )
            .gatewayAuthorizationStatus(tx.gatewayAuthorizationStatus)
            .nodoStatus(tx.nodoStatus)
            .paymentEndToEndId(tx.paymentEndToEndId)
            .operationId(tx.operationId)
            .eCommerceDetails(tx.geteCommerceDetails() as TransactionResultDto?)
            .nodoDetails(tx.nodoDetails as PositionPaymentSnapshotDtoDto?)
            .npgDetails(tx.npgDetails as SearchNpgOperationsResponseDto?)

    fun updateNote(noteId: String, noteText: String, userId: String): Mono<Long> {
        /*
           Update the note only if the limit time is not expired
        */
        val limitUpdateInstant = Instant.now().minus(noteUpdateLimitTime, ChronoUnit.MINUTES)
        return deadletterTransactionNoteRepository
            .updateNoteByIdIfRecent(noteId, noteText, Instant.now(), limitUpdateInstant, userId)
            .flatMap { count ->
                if (count > 0) {
                    logger.info("Note [{}] updated!", noteId)
                    Mono.just(count)
                } else {
                    Mono.error(InvalidNoteId())
                }
            }
    }

    fun deleteNote(noteId: String, userId: String): Mono<Unit> {
        /*
           Delete a note given the noteId if the limit time is not expired
        */
        val limitDeleteInstant = Instant.now().minus(noteDeleteLimitTime, ChronoUnit.MINUTES)
        return deadletterTransactionNoteRepository
            .deleteByIdAndUserIdAndCreatedAtAfter(noteId, userId, limitDeleteInstant)
            .flatMap { numDel ->
                if (numDel > 0) {
                    logger.info("Note [{}] deleted.", noteId)
                    Mono.just(Unit)
                } else {
                    Mono.error(InvalidNoteId())
                }
            }
    }

    fun getDailyStats(year: Int, month: Int): Mono<MonthStatsResponseDto> {
        val stats = calendarStatsRepository.getBetweenDates(year, month)

        return stats.collectList().map {
            val result = MonthStatsResponseDto()
            it.forEach { stat ->
                result.addStatsItem(
                    MonthStatsResponseStatsInnerDto()
                        .date(LocalDate.parse(stat.date))
                        .finalized(stat.finalized)
                        .notFinalized(stat.notFinalized)
                        .notAnalyzed(stat.notAnalyzed)
                )
            }
            return@map result
        }
    }

    fun updateStats(
        transactionId: String,
        transactionCreationDate: LocalDate,
        previousAction: Mono<Optional<ActionType>>,
        newAction: Mono<ActionType>,
    ): Mono<CalendarStats> {
        return Mono.zip(previousAction, newAction).flatMap { (oldOpt, new) ->
            logger.debug(
                "Updating stats on {} for {}: {} -> {}",
                transactionCreationDate,
                transactionId,
                oldOpt.getOrNull()?.type,
                new.type,
            )
            applyStatsTransitions(transactionCreationDate, listOf(oldOpt.getOrNull() to new))
        }
    }

    fun updateHistoricStats(from: LocalDate, to: LocalDate): Mono<MonthStatsResponseDto> {
        return getDeadletterTransactionsByDateRange(from, to, 0, 100)
            .flatMapMany { it.deadletterTransactions.toFlux() }
            .flatMap {
                deadletterTransactionActionRepository
                    .findFirstByTransactionIdOrderByTimestampDesc(it.transactionId)
                    .map { v -> Triple(true, v, it.insertionDate.toLocalDate()) }
                    .switchIfEmpty(Triple(false, null, it.insertionDate.toLocalDate()).toMono())
            }
            .collectMultimap(
                { it.third }, // insertionDate
                {
                    val (isPresent, actionEntry, _) = it
                    if (!isPresent) null else actionEntry.action.type
                },
            )
            .map { entries ->
                entries.map {
                    CalendarStats(
                        date = it.key.toString(),
                        finalized = it.value.count { v -> v == ActionType.Type.FINAL },
                        notFinalized = it.value.count { v -> v == ActionType.Type.NOT_FINAL },
                        notAnalyzed = it.value.count { v -> v == null },
                    )
                }
            }
            .map { l ->
                val listWithFilledEmptyDays = l.toMutableList()
                val dates = from.datesUntil(to.plusDays(1), Period.ofDays(1))
                dates.forEach { date ->
                    if (l.none { v -> v.date == date.toString() }) {
                        listWithFilledEmptyDays.add(
                            CalendarStats(
                                date = date.toString(),
                                finalized = 0,
                                notFinalized = 0,
                                notAnalyzed = 0,
                            )
                        )
                    }
                }
                listWithFilledEmptyDays.toList()
            }
            .flatMap { calendarStatsRepository.saveAll(it).collectList() }
            .map {
                val res = MonthStatsResponseDto()
                it.forEach { stat ->
                    res.addStatsItem(
                        MonthStatsResponseStatsInnerDto()
                            .date(LocalDate.parse(stat.date))
                            .finalized(stat.finalized)
                            .notFinalized(stat.notFinalized)
                            .notAnalyzed(stat.notAnalyzed)
                    )
                }
                res
            }
    }
}
