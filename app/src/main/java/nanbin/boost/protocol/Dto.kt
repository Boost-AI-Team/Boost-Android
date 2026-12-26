package nanbin.boost.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** PROTOCOL 8.1: capabilities, limits and hub identity. */
@Serializable
data class ServerInfo(
    val name: String = "",
    val version: String = "",
    val dshVersion: String = "",
)

@Serializable
data class ProtocolInfo(
    val version: Int = 1,
    val minSupported: Int = 1,
)

@Serializable
data class HubAvatar(
    val version: String = "",
    val dataUrl: String = "",
)

@Serializable
data class HubIdentity(
    val deviceId: String = "",
    val name: String = "",
    /** v2.4.0, optional: the computer's Windows account picture (data URL). */
    val avatar: HubAvatar? = null,
)

@Serializable
data class WorkspaceRoot(
    val rootId: String = "",
    val label: String = "",
)

@Serializable
data class BoostLimits(
    val maxJsonBodyBytes: Long = 1_048_576,
    val maxMessageUtf8Bytes: Long = 65_536,
    val maxHistoryLimit: Int = 200,
    val defaultHistoryLimit: Int = 50,
    val maxSessionListLimit: Int = 200,
    val defaultSessionListLimit: Int = 50,
    val maxListLimit: Int = 500,
    val defaultListLimit: Int = 100,
    val maxUploadBytes: Long = 2_147_483_648,
    val defaultChunkBytes: Long = 1_048_576,
    val maxChunkBytes: Long = 4_194_304,
    val eventRingSize: Int = 1024,
    val eventRingTtlMs: Long = 1_800_000,
    val heartbeatMs: Long = 15_000,
    val streamIdleTimeoutMs: Long = 45_000,
    val approvalTtlMs: Long = 120_000,
    val pairingTtlMs: Long = 180_000,
    val downloadTicketTtlMs: Long = 7_200_000,
    val uploadIdleTtlMs: Long = 86_400_000,
)

@Serializable
data class HealthResult(
    val server: ServerInfo = ServerInfo(),
    val protocol: ProtocolInfo = ProtocolInfo(),
    val hub: HubIdentity = HubIdentity(),
    val time: Long = 0,
    val capabilities: List<String> = emptyList(),
    val workspaceRoots: List<WorkspaceRoot> = emptyList(),
    val limits: BoostLimits = BoostLimits(),
)

/** PROTOCOL 8.2: one entry of the session list. */
@Serializable
data class SessionSummary(
    val sessionId: String = "",
    val title: String = "",
    val running: Boolean = false,
    val waitingForInput: Boolean = false,
    val updatedAt: Long = 0,
    val workspaceLabel: String? = null,
    val preview: String? = null,
    val agentPreset: String? = null,
    val projectId: String? = null,
    val projectLabel: String? = null,
)

@Serializable
data class SessionListResult(
    val items: List<SessionSummary> = emptyList(),
    val nextCursor: String? = null,
)

@Serializable
data class SessionCreateResult(
    val sessionId: String = "",
    val agentPreset: String? = null,
    val createdAt: Long = 0,
)

@Serializable
data class SessionWorkspaceOption(
    val workspaceId: String? = null,
    val rootId: String? = null,
    val label: String = "",
)

@Serializable
data class SessionWorkspacesResult(
    val items: List<SessionWorkspaceOption> = emptyList(),
)

@Serializable
data class SendMessageResult(
    val accepted: Boolean = false,
    val clientMessageId: String = "",
)

@Serializable
data class CancelResult(
    val accepted: Boolean = false,
)

@Serializable
data class ApproveResult(
    val approvalId: String = "",
    val outcome: String = "",
)

/** PROTOCOL 11.1: approval ownership of a session. */
@Serializable
data class ApprovalOwner(
    val mode: String = "desktop",
    val deviceId: String? = null,
)

@Serializable
data class ApprovalRequested(
    val approvalId: String = "",
    val sessionId: String = "",
    val toolName: String = "",
    val callId: String? = null,
    val reason: String? = null,
    val displayReason: Map<String, String>? = null,
    val requestedAt: Long = 0,
    val expiresAt: Long = 0,
)

@Serializable
data class ApprovalOutcomeRecord(
    val approvalId: String = "",
    val sessionId: String = "",
    val outcome: String = "",
    val resolvedBy: String = "",
    val resolvedAt: Long = 0,
)

/** PROTOCOL 11.4: runtime snapshot carried by ready and history. */
/** PROTOCOL v1.7: one pending prompt in DSH's live inbox queue. */
@Serializable
data class QueueItem(
    val itemId: String = "",
    val placement: String = "queued",
    val clientMessageId: String? = null,
    val text: String = "",
)

@Serializable
data class QueueResult(
    val queue: List<QueueItem> = emptyList(),
)

@Serializable
data class UpdateQueueResult(
    val accepted: Boolean = false,
    val queue: List<QueueItem>? = null,
)

/** PROTOCOL v1.8: DSH user-questions approval/question prompt. */
@Serializable
data class QuestionOption(
    val label: String = "",
    val description: String? = null,
)

@Serializable
data class QuestionRemember(
    val approve: String? = null,
    val reject: String? = null,
)

@Serializable
data class QuestionSubject(
    val name: String = "",
)

@Serializable
data class QuestionDisplay(
    val question: Map<String, String>? = null,
    val detail: Map<String, String>? = null,
    val approve: Map<String, String>? = null,
)

@Serializable
data class QuestionIntent(
    val kind: String = "",
    val approve: String? = null,
    val reject: String? = null,
    val remember: QuestionRemember? = null,
    val subject: QuestionSubject? = null,
    val display: QuestionDisplay? = null,
)

@Serializable
data class QuestionItem(
    val id: String = "",
    val question: String = "",
    val detail: String? = null,
    val header: String? = null,
    val options: List<QuestionOption> = emptyList(),
    val multiSelect: Boolean = false,
    val intent: QuestionIntent? = null,
)

@Serializable
data class PendingQuestion(
    val questionId: String = "",
    val sessionId: String = "",
    val questions: List<QuestionItem> = emptyList(),
    val requestedAt: Long = 0,
    val expiresAt: Long = 0,
)

@Serializable
data class QuestionAnswerItem(
    val id: String = "",
    val selected: List<String> = emptyList(),
    val custom: String? = null,
)

/** PROTOCOL v2.2: a desktop activity notification pulled by the phone. */
@Serializable
data class NotificationItem(
    val seq: Long = 0,
    val kind: String = "",
    val title: String = "",
    val body: String = "",
    val sessionId: String? = null,
    val createdAt: Long = 0,
)

@Serializable
data class NotificationsResult(
    val items: List<NotificationItem> = emptyList(),
    val cursor: Long = 0,
)

@Serializable
data class PendingQuestionsResult(
    val items: List<PendingQuestion> = emptyList(),
)

@Serializable
data class AnswerQuestionResult(
    val questionId: String = "",
    val answered: Boolean = false,
)

/** PROTOCOL v2.0: direct file offer between phone and PC. */
@Serializable
data class FileOfferUpload(
    val rootId: String = "",
    val path: String = "",
    val conflictPolicy: String = "rename",
)

@Serializable
data class FileOffer(
    val offerId: String = "",
    val direction: String = "",
    val name: String = "",
    val size: Long = 0,
    val relativeDir: String = "",
    val state: String = "",
    val createdAt: Long = 0,
    val expiresAt: Long = 0,
    val fromDeviceName: String = "",
    val upload: FileOfferUpload? = null,
)

@Serializable
data class FileOfferResult(
    val offer: FileOffer = FileOffer(),
)

@Serializable
data class FileOfferListResult(
    val incoming: List<FileOffer> = emptyList(),
    val outgoing: List<FileOffer> = emptyList(),
    val pendingOutgoing: List<FileOffer> = emptyList(),
)

@Serializable
data class AcceptFileOfferResult(
    val offer: FileOffer = FileOffer(),
    val download: DownloadTicket? = null,
    val upload: FileOfferUpload? = null,
)

@Serializable
data class SessionRuntimeView(
    val active: Boolean = false,
    val running: Boolean = false,
    val waitingForInput: Boolean = false,
    val approvalOwner: ApprovalOwner = ApprovalOwner(),
    val pendingApprovals: List<ApprovalRequested> = emptyList(),
    val recentApprovalOutcomes: List<ApprovalOutcomeRecord> = emptyList(),
    val queue: List<QueueItem> = emptyList(),
    val pendingQuestions: List<PendingQuestion> = emptyList(),
)

/** PROTOCOL 10.4: the durable event envelope. */
@Serializable
data class DurableEvent(
    val seq: Long = 0,
    val sessionId: String = "",
    val type: String = "",
    val ts: Long = 0,
    val data: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class HistoryResult(
    val sessionId: String = "",
    val epoch: String = "",
    val headSeq: Long = 0,
    val headCursor: String = "",
    val events: List<DurableEvent> = emptyList(),
    val hasMoreOlder: Boolean = false,
    val hasMoreNewer: Boolean = false,
    val state: SessionRuntimeView = SessionRuntimeView(),
)

/** PROTOCOL 8.7: workspace listing. */
@Serializable
data class WorkspaceEntry(
    val name: String = "",
    val path: String = "",
    val type: String = "file",
    val mtimeMs: Long = 0,
    val size: Long? = null,
    val etag: String? = null,
)

/**
 * PROTOCOL 8.7: one response shape covers both call styles.
 *
 * Without a rootId the server answers with the root list, with a rootId it
 * answers with the entries of that directory.
 */
@Serializable
data class WorkspaceListResult(
    val roots: List<WorkspaceRoot> = emptyList(),
    val rootId: String? = null,
    val path: String? = null,
    val entries: List<WorkspaceEntry> = emptyList(),
    val nextCursor: String? = null,
)

@Serializable
data class UploadStateResult(
    val transferId: String = "",
    val state: String = "",
)

@Serializable
data class DeleteResult(
    val deleted: Boolean = false,
    val path: String? = null,
)

@Serializable
data class RenameResult(
    val from: String = "",
    val to: String = "",
    val renamed: Boolean = false,
)

/** PROTOCOL 12.3.1: download ticket. */
@Serializable
data class DownloadTicket(
    val transferId: String = "",
    val rootId: String = "",
    val path: String = "",
    val name: String = "",
    val size: Long = 0,
    val mtimeMs: Long = 0,
    val etag: String? = null,
    val sha256: String? = null,
    val expiresAt: Long = 0,
    val contentUrl: String = "",
)

/** PROTOCOL 12.4.1: upload session descriptor. */
@Serializable
data class UploadDescriptor(
    val transferId: String = "",
    val state: String = "",
    val rootId: String = "",
    val path: String = "",
    val size: Long = 0,
    val offset: Long = 0,
    val chunkSize: Long = 0,
    val maxChunkBytes: Long = 0,
    val conflictPolicy: String? = null,
    val sha256: String? = null,
    val expiresAt: Long = 0,
    val finalPath: String? = null,
    val completedAt: Long? = null,
    val mtimeMs: Long? = null,
    val finalSha256: String? = null,
)

@Serializable
data class UploadChunkResult(
    val transferId: String = "",
    val state: String = "",
    val offset: Long = 0,
    val size: Long = 0,
    val allBytesReceived: Boolean = false,
)

@Serializable
data class UploadCompleteResult(
    val transferId: String = "",
    val state: String = "",
    val rootId: String = "",
    val path: String = "",
    val finalPath: String = "",
    val size: Long = 0,
    val mtimeMs: Long? = null,
    val sha256: String? = null,
)

/** PROTOCOL 6.4: pairing endpoints on the LAN gateway. */
@Serializable
data class PairDevice(
    val deviceId: String = "",
    val name: String = "",
    val platform: String = "android",
    val model: String? = null,
    val appVersion: String = "",
)

/** PROTOCOL 6.4.1: the device description sent with a pairing request. */
@Serializable
data class PairDeviceRequest(
    val deviceId: String,
    val name: String,
    val platform: String,
    val model: String? = null,
    val appVersion: String,
    val protocolVersion: Int,
)

@Serializable
data class PairRequestResult(
    val pairId: String = "",
    val state: String = "",
    val expiresAt: Long = 0,
    val sas: String = "",
)

@Serializable
data class PairStatusResult(
    val pairId: String = "",
    val state: String = "",
    val expiresAt: Long = 0,
    val sas: String? = null,
    val token: String? = null,
    val tokenId: String? = null,
    val hub: HubIdentity? = null,
    val device: PairDevice? = null,
)

@Serializable
data class PairAckResult(
    val pairId: String = "",
    val state: String = "",
)

/** PROTOCOL 6.4.4 (v1.1): response of LAN discovery + verification-code connection. */
@Serializable
data class PairCodeResult(
    val pairId: String = "",
    val state: String = "",
    val expiresAt: Long = 0,
    val sas: String? = null,
    val token: String? = null,
    val tokenId: String? = null,
    val hub: HubIdentity? = null,
    val device: PairDevice? = null,
    val pairingToken: String? = null,
)

/** PROTOCOL 6.4.5: phone asks the desktop to pop a verification-code window. */
@Serializable
data class PairInitiateResult(
    val pairId: String = "",
    val state: String = "",
    val expiresAt: Long = 0,
)

/** PROTOCOL 6.4.6: authenticated phone revokes its own pairing on the desktop. */
@Serializable
data class UnpairResult(
    val deviceId: String = "",
    val revoked: Boolean = false,
)

/** PROTOCOL v1.3: DSH model/reasoning picker data for one session. */
@Serializable
data class ReasoningEffortOption(
    val id: String = "",
    val name: String = "",
    val description: String? = null,
)

@Serializable
data class ModelOption(
    val provider: String = "",
    val model: String = "",
    val name: String = "",
    val description: String? = null,
    val reasoningEfforts: List<ReasoningEffortOption> = emptyList(),
    val defaultReasoningEffort: String? = null,
    val inputModalities: List<String>? = null,
)

@Serializable
data class ModelSelection(
    val provider: String = "",
    val model: String = "",
    val reasoningEffort: String? = null,
)

@Serializable
data class SessionOptions(
    val current: ModelSelection? = null,
    val models: List<ModelOption> = emptyList(),
)

@Serializable
data class SelectModelResult(
    val selected: ModelSelection = ModelSelection(),
)
