package nanbin.boost.net

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.put
import nanbin.boost.protocol.ApproveResult
import nanbin.boost.protocol.BoostJson
import nanbin.boost.protocol.CancelResult
import nanbin.boost.protocol.DeleteResult
import nanbin.boost.protocol.DownloadTicket
import nanbin.boost.protocol.HealthResult
import nanbin.boost.protocol.HistoryResult
import nanbin.boost.protocol.PairAckResult
import nanbin.boost.protocol.PairCodeResult
import nanbin.boost.protocol.PairInitiateResult
import nanbin.boost.protocol.UnpairResult
import nanbin.boost.protocol.SessionOptions
import nanbin.boost.protocol.SelectModelResult
import nanbin.boost.protocol.SessionWorkspacesResult
import nanbin.boost.protocol.QueueResult
import nanbin.boost.protocol.UpdateQueueResult
import nanbin.boost.protocol.QuestionAnswerItem
import nanbin.boost.protocol.AnswerQuestionResult
import nanbin.boost.protocol.PendingQuestionsResult
import nanbin.boost.protocol.NotificationsResult
import nanbin.boost.protocol.FileOfferResult
import nanbin.boost.protocol.FileOfferListResult
import nanbin.boost.protocol.AcceptFileOfferResult
import nanbin.boost.protocol.TokenFormat
import nanbin.boost.protocol.PairDeviceRequest
import nanbin.boost.protocol.PairRequestResult
import nanbin.boost.protocol.PairStatusResult
import nanbin.boost.protocol.RenameResult
import nanbin.boost.protocol.SendMessageResult
import nanbin.boost.protocol.SessionCreateResult
import nanbin.boost.protocol.SessionListResult
import nanbin.boost.protocol.UploadCompleteResult
import nanbin.boost.protocol.UploadDescriptor
import nanbin.boost.protocol.UploadStateResult
import nanbin.boost.protocol.WorkspaceListResult

/**
 * The typed RPC surface of the client.
 *
 * PROTOCOL security baseline 4: only the whitelist below can be called.
 * There is no generic invoke, no host port parameter and no free form method
 * name coming from user input.
 */
class BoostClient(
    private val http: BoostHttp,
    private val token: String?,
) {
    suspend fun health(): HealthResult =
        http.rpc(METHOD_HEALTH, buildJsonObject { }, HealthResult.serializer(), token)

    suspend fun sessionList(cursor: String?, limit: Int?): SessionListResult =
        http.rpc(
            METHOD_SESSION_LIST,
            buildJsonObject {
                if (cursor != null) put("cursor", cursor)
                if (limit != null) put("limit", limit)
            },
            SessionListResult.serializer(),
            token,
        )

    suspend fun sessionCreate(
        clientRequestId: String,
        rootId: String?,
        agentPreset: String?,
        workspaceId: String? = null,
    ): SessionCreateResult =
        http.rpc(
            METHOD_SESSION_CREATE,
            buildJsonObject {
                put("clientRequestId", clientRequestId)
                if (rootId != null) put("rootId", rootId)
                if (workspaceId != null) put("workspaceId", workspaceId)
                if (agentPreset != null) put("agentPreset", agentPreset)
            },
            SessionCreateResult.serializer(),
            token,
        )

    suspend fun sessionWorkspaces(): SessionWorkspacesResult = http.rpc(
        METHOD_SESSION_WORKSPACES,
        buildJsonObject {},
        SessionWorkspacesResult.serializer(),
        token,
    )

    suspend fun sessionQueue(sessionId: String): QueueResult = http.rpc(
        METHOD_SESSION_QUEUE,
        buildJsonObject { put("sessionId", sessionId) },
        QueueResult.serializer(),
        token,
    )

    suspend fun updateQueue(sessionId: String, itemId: String, action: String): UpdateQueueResult = http.rpc(
        METHOD_SESSION_UPDATE_QUEUE,
        buildJsonObject {
            put("sessionId", sessionId)
            put("itemId", itemId)
            put("action", action)
        },
        UpdateQueueResult.serializer(),
        token,
    )

    suspend fun answerQuestion(
        sessionId: String,
        questionId: String,
        answers: List<QuestionAnswerItem>,
    ): AnswerQuestionResult = http.rpc(
        METHOD_SESSION_ANSWER_QUESTION,
        buildJsonObject {
            put("sessionId", sessionId)
            put("questionId", questionId)
            put("answers", buildJsonArray {
                answers.forEach { answer ->
                    addJsonObject {
                        put("id", answer.id)
                        put("selected", buildJsonArray { answer.selected.forEach { add(JsonPrimitive(it)) } })
                        if (!answer.custom.isNullOrBlank()) put("custom", answer.custom)
                    }
                }
            })
        },
        AnswerQuestionResult.serializer(),
        token,
    )

    /** PROTOCOL v2.2: every agent question still answerable on this phone, across sessions. */
    suspend fun pendingQuestions(): PendingQuestionsResult = http.rpc(
        METHOD_QUESTIONS_PENDING,
        buildJsonObject {},
        PendingQuestionsResult.serializer(),
        token,
    )

    /** PROTOCOL v2.2: pull desktop notifications newer than the last cursor (null = bootstrap only). */
    suspend fun pullNotifications(afterSeq: Long?): NotificationsResult = http.rpc(
        METHOD_NOTIFICATIONS_PULL,
        buildJsonObject { if (afterSeq != null) put("afterSeq", afterSeq) },
        NotificationsResult.serializer(),
        token,
    )

    suspend fun fileOffer(
        clientOfferId: String,
        name: String,
        size: Long,
        relativeDir: String = "",
    ): FileOfferResult = http.rpc(
        METHOD_FILE_OFFER,
        buildJsonObject {
            put("clientOfferId", clientOfferId)
            put("direction", "to_pc")
            put("name", name)
            put("size", size)
            if (relativeDir.isNotBlank()) put("relativeDir", relativeDir)
        },
        FileOfferResult.serializer(),
        token,
    )

    suspend fun fileOffers(): FileOfferListResult = http.rpc(
        METHOD_FILE_OFFERS, buildJsonObject {}, FileOfferListResult.serializer(), token,
    )

    suspend fun fileOfferStatus(offerId: String): FileOfferResult = http.rpc(
        METHOD_FILE_OFFER_STATUS,
        buildJsonObject { put("offerId", offerId) },
        FileOfferResult.serializer(),
        token,
    )

    suspend fun acceptFileOffer(offerId: String): AcceptFileOfferResult = http.rpc(
        METHOD_FILE_ACCEPT_OFFER,
        buildJsonObject { put("offerId", offerId) },
        AcceptFileOfferResult.serializer(),
        token,
    )

    suspend fun rejectFileOffer(offerId: String): FileOfferResult = http.rpc(
        METHOD_FILE_REJECT_OFFER,
        buildJsonObject { put("offerId", offerId) },
        FileOfferResult.serializer(),
        token,
    )

    suspend fun cancelFileOffer(offerId: String): FileOfferResult = http.rpc(
        METHOD_FILE_CANCEL_OFFER,
        buildJsonObject { put("offerId", offerId) },
        FileOfferResult.serializer(),
        token,
    )

    suspend fun sessionHistory(
        sessionId: String,
        limit: Int?,
        beforeSeq: Long?,
        afterSeq: Long?,
        epoch: String?,
    ): HistoryResult = http.rpc(
        METHOD_SESSION_HISTORY,
        buildJsonObject {
            put("sessionId", sessionId)
            if (limit != null) put("limit", limit)
            if (beforeSeq != null) put("beforeSeq", beforeSeq)
            if (afterSeq != null) put("afterSeq", afterSeq)
            if (epoch != null) put("epoch", epoch)
        },
        HistoryResult.serializer(),
        token,
    )

    suspend fun sendMessage(
        sessionId: String,
        clientMessageId: String,
        text: String,
        mode: String = "queue",
    ): SendMessageResult = http.rpc(
        METHOD_SEND_MESSAGE,
        buildJsonObject {
            put("sessionId", sessionId)
            put("clientMessageId", clientMessageId)
            put("text", text)
            put("mode", mode)
        },
        SendMessageResult.serializer(),
        token,
    )

    suspend fun cancel(sessionId: String): CancelResult = http.rpc(
        METHOD_CANCEL,
        buildJsonObject { put("sessionId", sessionId) },
        CancelResult.serializer(),
        token,
    )

    suspend fun sessionOptions(sessionId: String): SessionOptions = http.rpc(
        METHOD_SESSION_OPTIONS,
        buildJsonObject { put("sessionId", sessionId) },
        SessionOptions.serializer(),
        token,
    )

    suspend fun selectModel(
        sessionId: String,
        provider: String,
        model: String,
        reasoningEffort: String? = null,
    ): SelectModelResult = http.rpc(
        METHOD_SESSION_SELECT_MODEL,
        buildJsonObject {
            put("sessionId", sessionId)
            put("provider", provider)
            put("model", model)
            if (!reasoningEffort.isNullOrBlank()) put("reasoningEffort", reasoningEffort)
        },
        SelectModelResult.serializer(),
        token,
    )

    suspend fun approveToolCall(sessionId: String, approvalId: String, decision: String): ApproveResult = http.rpc(
        METHOD_APPROVE,
        buildJsonObject {
            put("sessionId", sessionId)
            put("approvalId", approvalId)
            put("decision", decision)
        },
        ApproveResult.serializer(),
        token,
    )

    suspend fun workspaceList(rootId: String?, path: String?, cursor: String?, limit: Int?): WorkspaceListResult =
        http.rpc(
            METHOD_WORKSPACE_LIST,
            buildJsonObject {
                if (rootId != null) put("rootId", rootId)
                if (path != null) put("path", path)
                if (cursor != null) put("cursor", cursor)
                if (limit != null) put("limit", limit)
            },
            WorkspaceListResult.serializer(),
            token,
        )

    suspend fun workspaceDelete(rootId: String, path: String, recursive: Boolean): DeleteResult = http.rpc(
        METHOD_WORKSPACE_DELETE,
        buildJsonObject {
            put("rootId", rootId)
            put("path", path)
            put("recursive", recursive)
        },
        DeleteResult.serializer(),
        token,
    )

    suspend fun workspaceRename(rootId: String, from: String, to: String, overwrite: Boolean): RenameResult = http.rpc(
        METHOD_WORKSPACE_RENAME,
        buildJsonObject {
            put("rootId", rootId)
            put("from", from)
            put("to", to)
            put("overwrite", overwrite)
        },
        RenameResult.serializer(),
        token,
    )

    suspend fun downloadTicket(rootId: String, path: String): DownloadTicket = http.rpc(
        METHOD_WORKSPACE_DOWNLOAD,
        buildJsonObject {
            put("rootId", rootId)
            put("path", path)
        },
        DownloadTicket.serializer(),
        token,
    )

    suspend fun uploadBegin(
        clientUploadId: String,
        rootId: String,
        path: String,
        size: Long,
        sha256: String?,
        conflictPolicy: String,
    ): UploadDescriptor = http.rpc(
        METHOD_WORKSPACE_UPLOAD,
        buildJsonObject {
            put("clientUploadId", clientUploadId)
            put("rootId", rootId)
            put("path", path)
            put("size", size)
            if (sha256 != null) put("sha256", sha256)
            put("conflictPolicy", conflictPolicy)
        },
        UploadDescriptor.serializer(),
        token,
    )

    /** PROTOCOL 12.4.3: the authoritative state of an upload session. */
    suspend fun uploadStatus(transferId: String): UploadDescriptor =
        http.request("GET", "/remote/uploads/" + transferId, token, UploadDescriptor.serializer())

    /** PROTOCOL 12.4.4: the atomic finalisation of an upload session. */
    suspend fun uploadComplete(transferId: String): UploadCompleteResult =
        http.request(
            "POST",
            "/remote/uploads/" + transferId + "/complete",
            token,
            UploadCompleteResult.serializer(),
            body = "{}",
        )

    /** PROTOCOL 12.4.5: cancel an upload session and drop its part file. */
    suspend fun uploadCancel(transferId: String): UploadStateResult =
        http.request("DELETE", "/remote/uploads/" + transferId, token, UploadStateResult.serializer())

    /** PROTOCOL 6.4: pairing endpoints, authenticated with the pairing ticket. */
    suspend fun pairRequest(pairId: String, device: PairDeviceRequest, ticket: String): PairRequestResult =
        http.request(
            "POST",
            PATH_PAIR_REQUEST,
            token = ticket,
            deserializer = PairRequestResult.serializer(),
            body = buildJsonObject {
                put("pairId", pairId)
                put("device", BoostJson.instance.encodeToJsonElement(PairDeviceRequest.serializer(), device))
            }.toString(),
        )

    suspend fun pairStatus(pairId: String, ticket: String): PairStatusResult = http.request(
        "POST",
        PATH_PAIR_STATUS,
        token = ticket,
        deserializer = PairStatusResult.serializer(),
        body = buildJsonObject { put("pairId", pairId) }.toString(),
    )

    suspend fun pairAck(pairId: String, tokenId: String, ticket: String): PairAckResult = http.request(
        "POST",
        PATH_PAIR_ACK,
        token = ticket,
        deserializer = PairAckResult.serializer(),
        body = buildJsonObject {
            put("pairId", pairId)
            put("tokenId", tokenId)
        }.toString(),
    )

    /**
     * PROTOCOL 6.4.4 (v1.1): LAN discovery + phone-entered verification code.
     * The verification credential is `dshv1.<hubId>.<6 digits>` and body is
     * top-level `{device}`; there is no QR ticket in this mode.
     */
    suspend fun pairByCode(device: PairDeviceRequest, verificationToken: String): PairCodeResult = http.request(
        "POST",
        PATH_PAIR_CODE,
        token = verificationToken,
        deserializer = PairCodeResult.serializer(),
        body = buildJsonObject {
            put("device", BoostJson.instance.encodeToJsonElement(PairDeviceRequest.serializer(), device))
        }.toString(),
    )

    /**
     * PROTOCOL 6.4.5 (v1.2): ask the desktop to pop a verification-code window.
     * The response contains only pairId/state/expiresAt; the 6-digit code is
     * displayed on the computer and must be typed by the user.
     */
    suspend fun pairInitiate(hubId: String, device: PairDeviceRequest): PairInitiateResult {
        val credential = TokenFormat.initiationToken(hubId)
        return http.request(
            "POST",
            PATH_PAIR_INITIATE,
            token = credential,
            deserializer = PairInitiateResult.serializer(),
            body = buildJsonObject {
                put("device", BoostJson.instance.encodeToJsonElement(PairDeviceRequest.serializer(), device))
            }.toString(),
        )
    }

    /** PROTOCOL 6.4.6 (v1.2): self-unpair from the phone; the desktop removes the pairing at once. */
    suspend fun unpairSelf(): UnpairResult = http.request(
        "POST",
        PATH_UNPAIR,
        token = token,
        deserializer = UnpairResult.serializer(),
        body = "{}",
    )

    companion object {
        const val METHOD_HEALTH = "health"
        const val METHOD_SESSION_LIST = "session.list"
        const val METHOD_SESSION_CREATE = "session.create"
        const val METHOD_SESSION_HISTORY = "session.history"
        const val METHOD_SEND_MESSAGE = "session.sendMessage"
        const val METHOD_CANCEL = "session.cancel"
        const val METHOD_SESSION_OPTIONS = "session.options"
        const val METHOD_SESSION_SELECT_MODEL = "session.selectModel"
        const val METHOD_SESSION_WORKSPACES = "session.workspaces"
        const val METHOD_SESSION_QUEUE = "session.queue"
        const val METHOD_SESSION_UPDATE_QUEUE = "session.updateQueue"
        const val METHOD_SESSION_ANSWER_QUESTION = "session.answerQuestion"
        const val METHOD_QUESTIONS_PENDING = "questions.pending"
        const val METHOD_NOTIFICATIONS_PULL = "notifications.pull"
        const val METHOD_FILE_OFFER = "file.offer"
        const val METHOD_FILE_OFFERS = "file.offers"
        const val METHOD_FILE_OFFER_STATUS = "file.offerStatus"
        const val METHOD_FILE_ACCEPT_OFFER = "file.acceptOffer"
        const val METHOD_FILE_REJECT_OFFER = "file.rejectOffer"
        const val METHOD_FILE_CANCEL_OFFER = "file.cancelOffer"
        const val METHOD_APPROVE = "session.approveToolCall"
        const val METHOD_WORKSPACE_LIST = "workspace.list"
        const val METHOD_WORKSPACE_DELETE = "workspace.delete"
        const val METHOD_WORKSPACE_RENAME = "workspace.rename"
        const val METHOD_WORKSPACE_DOWNLOAD = "workspace.download"
        const val METHOD_WORKSPACE_UPLOAD = "workspace.upload"
        const val PATH_PAIR_REQUEST = "/remote/pair/request"
        const val PATH_PAIR_STATUS = "/remote/pair/status"
        const val PATH_PAIR_ACK = "/remote/pair/ack"
        const val PATH_PAIR_CODE = "/remote/pair/code"
        const val PATH_PAIR_INITIATE = "/remote/pair/initiate"
        const val PATH_UNPAIR = "/remote/unpair"
    }
}
