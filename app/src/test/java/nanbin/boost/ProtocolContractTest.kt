package nanbin.boost

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nanbin.boost.net.BoostClient
import nanbin.boost.net.BoostHttp
import nanbin.boost.net.SseFrame
import nanbin.boost.net.SseParser
import nanbin.boost.net.TransferPolicy
import nanbin.boost.protocol.BoostException
import nanbin.boost.protocol.ErrorCodes
import nanbin.boost.protocol.BoostJson
import nanbin.boost.protocol.PairDeviceRequest
import nanbin.boost.protocol.PairQr
import nanbin.boost.protocol.ServerAddressParser
import nanbin.boost.protocol.QrValidation
import nanbin.boost.protocol.TokenFormat
import okio.Buffer
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * PROTOCOL 17.4: the contract tests of the phone.
 *
 * The fixtures are the ones of appendix A, the download and upload routing
 * follows section 12 and 13.
 */
class ProtocolContractTest {

    private val pairingToken =
        "dshp1.ERITFBUWFxgZGhsc.AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8gISIjJCUmJygpKissLS4vMDEyMzQ1Njc4OTo7PD0-P0BBQkNERUZH"
    private val permanentToken =
        "dsh1.AQIDBAUGBwgJ.AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8gISIjJCUmJygpKissLS4vMDEyMzQ1Njc4OTo7PD0-P0BBQkNERUZH"

    @Test
    fun sasMatchesTheProtocolVector() {
        assertEquals("393671", TokenFormat.sas("ERITFBUWFxgZGhsc", pairingToken))
    }

    @Test
    fun tokenShapesAreValidated() {
        assertTrue(TokenFormat.isPermanentToken(permanentToken))
        assertTrue(TokenFormat.isPairingTicket(pairingToken))
        assertEquals("AQIDBAUGBwgJ", TokenFormat.tokenId(permanentToken))
        assertEquals("ERITFBUWFxgZGhsc", TokenFormat.pairId(pairingToken))
        assertEquals(114, permanentToken.length)
        assertEquals(119, pairingToken.length)
    }

    @Test
    fun qrPayloadIsValidatedBeforeAnyRequest() {
        val valid = """{"v":1,"t":"dsh.pair","dev":"0f3f6e8e-6a0c-4b8c-9d1e-7b2f4a6c8d10","name":"DESKTOP-DEV",""" +
            """"id":"ERITFBUWFxgZGhsc","hosts":["192.168.1.23:18396"],"exp":1770000180000,"tok":"$pairingToken"}"""
        val parsed = PairQr.validate(valid, 1770000000000)
        assertTrue(parsed is QrValidation.Valid)

        val expired = valid.replace("\"exp\":1770000180000", "\"exp\":1760000000000")
        assertTrue(PairQr.validate(expired, 1770000000000) is QrValidation.Invalid)

        val mismatched = valid.replace("\"id\":\"ERITFBUWFxgZGhsc\"", "\"id\":\"AAAAAAAAAAAAAA\"")
        assertTrue(PairQr.validate(mismatched, 1770000000000) is QrValidation.Invalid)

        val loopback = valid.replace("192.168.1.23:18396", "127.0.0.1:18396")
        assertTrue(PairQr.validate(loopback, 1770000000000) is QrValidation.Invalid)
    }

    @Test
    fun rpcSendsTheProtocolHeaders() = runBlocking {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"requestId":"r1","result":{"hub":{"deviceId":"h1","name":"PC"},"time":1}}""",
            ),
        )
        val http = BoostHttp(server.url("/").toString().trimEnd('/'))
        val client = BoostClient(http, permanentToken)
        client.health()
        val request = server.takeRequest()
        assertEquals("/remote/rpc/health", request.path)
        assertEquals("Bearer " + permanentToken, request.getHeader("Authorization"))
        assertEquals("1", request.getHeader("X-Boost-Protocol"))
        assertNotNull(request.getHeader("X-Request-Id"))
        assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
        assertEquals("identity", request.getHeader("Accept-Encoding"))
        server.shutdown()
    }

    @Test
    fun rpcFailureCarriesTheErrorCode() = runBlocking {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse().setResponseCode(409).setBody(
                """{"ok":false,"requestId":"r1","error":{"code":"session/busy","message":"busy","retryable":true}}""",
            ),
        )
        val client = BoostClient(BoostHttp(server.url("/").toString().trimEnd('/')), permanentToken)
        try {
            client.sessionList(null, 50)
            fail("expected a BoostException")
        } catch (e: BoostException) {
            assertEquals(ErrorCodes.SESSION_BUSY, e.code)
            assertTrue(e.retryable)
            assertEquals(409, e.httpStatus)
        }
        server.shutdown()
    }

    @Test
    fun redirectsAreNeverFollowed() = runBlocking {
        val server = MockWebServer()
        server.start()
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "http://example.com"))
        val client = BoostClient(BoostHttp(server.url("/").toString().trimEnd('/')), permanentToken)
        try {
            client.health()
            fail("expected a BoostException")
        } catch (e: BoostException) {
            assertEquals(ErrorCodes.REQUEST_REDIRECT_NOT_SUPPORTED, e.code)
        }
        server.shutdown()
    }

    @Test
    fun invalidTokenStopsTheClient() = runBlocking {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse().setResponseCode(401).setBody(
                """{"ok":false,"error":{"code":"auth/invalid_token","message":"nope","retryable":false}}""",
            ),
        )
        val client = BoostClient(BoostHttp(server.url("/").toString().trimEnd('/')), permanentToken)
        try {
            client.health()
            fail("expected a BoostException")
        } catch (e: BoostException) {
            assertEquals(ErrorCodes.AUTH_INVALID_TOKEN, e.code)
            assertTrue(e.authInvalid)
        }
        server.shutdown()
    }

    @Test
    fun sseFramesAreDecoded() {
        val raw = """: hb

event: ready
data: {"type":"ready","v":1,"sessionId":"s_1","epoch":"ep_1","headSeq":40,"resuming":true,"replayFromSeq":null,"state":{"active":true,"running":true}}

id: ep_1:41
event: tool.call
data: {"seq":41,"sessionId":"s_1","type":"tool.call","ts":1770000101200,"data":{"callId":"c1","name":"pwsh"}}

event: assistant.delta
data: {"type":"assistant.delta","sessionId":"s_1","attemptId":"a1","turn":2,"step":1,"channel":"text","index":0,"delta":"hi"}

event: resync_required
data: {"type":"resync_required","sessionId":"s_1","reason":"cursor_evicted","headSeq":42,"earliestAvailableSeq":40}

event: revoked
data: {"type":"revoked","reason":"device_revoked"}

"""
        val frames = ArrayList<SseFrame>()
        SseParser.parse(Buffer().writeUtf8(raw)) { frames.add(it) }

        assertTrue(frames[0] is SseFrame.Ready)
        val ready = frames[0] as SseFrame.Ready
        assertEquals("ep_1", ready.epoch)
        assertEquals(40L, ready.headSeq)

        val durable = frames[1] as SseFrame.Durable
        assertEquals("ep_1:41", durable.id)
        assertEquals("tool.call", durable.event.type)

        assertTrue(frames[2] is SseFrame.Ephemeral)
        assertEquals("assistant.delta", (frames[2] as SseFrame.Ephemeral).type)

        assertTrue(frames[3] is SseFrame.ResyncRequired)
        assertEquals("cursor_evicted", (frames[3] as SseFrame.ResyncRequired).reason)

        assertTrue(frames[4] is SseFrame.Revoked)
    }

    @Test
    fun downloadStatusRoutingFollowsTheProtocol() {
        assertEquals(
            TransferPolicy.Download.APPEND,
            TransferPolicy.decideDownload(206, "bytes 100-199/200", 100, 200, 100).action,
        )
        assertEquals(
            TransferPolicy.Download.RESET,
            TransferPolicy.decideDownload(206, "bytes 0-199/200", 200, 200, 100).action,
        )
        assertEquals(
            TransferPolicy.Download.OVERWRITE,
            TransferPolicy.decideDownload(200, null, 200, 200, 100).action,
        )
        assertEquals(
            TransferPolicy.Download.COMPLETE,
            TransferPolicy.decideDownload(416, "bytes */200", null, 200, 200).action,
        )
        assertEquals(
            TransferPolicy.Download.RESET,
            TransferPolicy.decideDownload(416, "bytes */200", null, 200, 100).action,
        )
        assertEquals(
            TransferPolicy.Download.RESET,
            TransferPolicy.decideDownload(412, null, null, 200, 0, "transfer/source_changed").action,
        )
        assertEquals(
            TransferPolicy.Download.RESET,
            TransferPolicy.decideDownload(410, null, null, 200, 0, "transfer/expired").action,
        )
        assertEquals(
            TransferPolicy.Download.AUTH,
            TransferPolicy.decideDownload(401, null, null, 200, 0).action,
        )
        assertEquals(
            TransferPolicy.Download.RETRY,
            TransferPolicy.decideDownload(500, null, null, 200, 0).action,
        )
        assertEquals(
            TransferPolicy.Download.FAIL,
            TransferPolicy.decideDownload(302, null, null, 200, 0).action,
        )
    }

    @Test
    fun uploadStatusRoutingFollowsTheProtocol() {
        assertEquals(TransferPolicy.Upload.ACCEPT, TransferPolicy.decideUpload(200).action)
        assertEquals(
            TransferPolicy.Upload.CALIBRATE,
            TransferPolicy.decideUpload(409, "transfer/offset_mismatch").action,
        )
        assertEquals(
            TransferPolicy.Upload.RETRY_CHUNK,
            TransferPolicy.decideUpload(409, "transfer/checksum_mismatch").action,
        )
        assertEquals(TransferPolicy.Upload.RESTART, TransferPolicy.decideUpload(410).action)
        assertEquals(TransferPolicy.Upload.AUTH, TransferPolicy.decideUpload(401).action)
        assertEquals(TransferPolicy.Upload.RETRY, TransferPolicy.decideUpload(503).action)
    }

    @Test
    fun uploadSessionEndpointsUseTheProtocolPaths() = runBlocking {
        val server = MockWebServer()
        server.start()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"result":{"transferId":"upl_1","state":"uploading","offset":1048576,"size":10485760}}""",
            ),
        )
        val client = BoostClient(BoostHttp(server.url("/").toString().trimEnd('/')), permanentToken)
        val status = client.uploadStatus("upl_1")
        assertEquals(1048576L, status.offset)
        val statusRequest = server.takeRequest()
        assertEquals("GET", statusRequest.method)
        assertEquals("/remote/uploads/upl_1", statusRequest.path)

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"result":{"transferId":"upl_1","state":"completed","rootId":"r_1","path":"a.txt","finalPath":"a.txt","size":10}}""",
            ),
        )
        val completed = client.uploadComplete("upl_1")
        assertEquals("completed", completed.state)
        val completeRequest = server.takeRequest()
        assertEquals("POST", completeRequest.method)
        assertEquals("/remote/uploads/upl_1/complete", completeRequest.path)
        server.shutdown()
    }

    @Test
    fun pairingUsesTheLanPairRoutesAndTopLevelBodies() = runBlocking {
        val server = MockWebServer()
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        val client = BoostClient(BoostHttp(base), pairingToken)
        val pairId = "ERITFBUWFxgZGhsc"

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"requestId":"r1","result":{"pairId":"$pairId","state":"pending_confirmation","expiresAt":1770000180000,"sas":"393671"}}""",
            ),
        )
        val device = PairDeviceRequest(
            deviceId = "9b2fd1a4-1d2e-4c37-9a55-6f0e8b3a7c11",
            name = "Pixel 9",
            platform = "android",
            appVersion = "0.1.0",
            protocolVersion = 1,
        )
        assertEquals("393671", client.pairRequest(pairId, device, pairingToken).sas)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/remote/pair/request", request.path)
        assertEquals("Bearer " + pairingToken, request.getHeader("Authorization"))
        assertTrue(request.getHeader("Content-Type")!!.startsWith("application/json"))
        val requestBody = BoostJson.instance.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals(pairId, requestBody["pairId"]!!.jsonPrimitive.content)
        val deviceBody = requestBody["device"]!!.jsonObject
        assertEquals(device.deviceId, deviceBody["deviceId"]!!.jsonPrimitive.content)
        assertEquals("android", deviceBody["platform"]!!.jsonPrimitive.content)
        assertEquals("1", deviceBody["protocolVersion"]!!.jsonPrimitive.content)
        assertEquals(null, requestBody["params"])

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"requestId":"r2","result":{"pairId":"$pairId","state":"confirmed","expiresAt":1770000180000,"token":"$permanentToken","tokenId":"AQIDBAUGBwgJ","hub":{"deviceId":"h1","name":"PC"},"device":{"deviceId":"d1","name":"Pixel 9","platform":"android","appVersion":"0.1.0"}}}""",
            ),
        )
        val confirmed = client.pairStatus(pairId, pairingToken)
        assertEquals("confirmed", confirmed.state)
        val statusRequest = server.takeRequest()
        assertEquals("/remote/pair/status", statusRequest.path)
        val statusBody = BoostJson.instance.parseToJsonElement(statusRequest.body.readUtf8()).jsonObject
        assertEquals(pairId, statusBody["pairId"]!!.jsonPrimitive.content)
        assertEquals(null, statusBody["params"])

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"requestId":"r3","result":{"pairId":"$pairId","state":"completed"}}""",
            ),
        )
        val ack = client.pairAck(pairId, "AQIDBAUGBwgJ", pairingToken)
        assertEquals("completed", ack.state)
        val ackRequest = server.takeRequest()
        assertEquals("/remote/pair/ack", ackRequest.path)
        val ackBody = BoostJson.instance.parseToJsonElement(ackRequest.body.readUtf8()).jsonObject
        assertEquals(pairId, ackBody["pairId"]!!.jsonPrimitive.content)
        assertEquals("AQIDBAUGBwgJ", ackBody["tokenId"]!!.jsonPrimitive.content)
        assertEquals(null, ackBody["params"])
        server.shutdown()
    }

    @Test
    fun lanCodeConnectionUsesVerificationBearerAndTopLevelDevice() = runBlocking {
        val server = MockWebServer()
        server.start()
        val hubId = "0f3f6e8e-6a0c-4b8c-9d1e-7b2f4a6c8d10"
        val code = "393671"
        val verification = TokenFormat.verificationToken(hubId, code)
        assertTrue(TokenFormat.isVerificationToken(verification))
        assertEquals("dshv1.$hubId.$code", verification)
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"requestId":"r1","result":{"pairId":"pair1","state":"confirmed","expiresAt":1770000180000,"sas":"$code","token":"$permanentToken","tokenId":"AQIDBAUGBwgJ","hub":{"deviceId":"$hubId","name":"PC"},"device":{"deviceId":"d1","name":"Pixel 9","platform":"android","appVersion":"0.1.0"},"pairingToken":"$pairingToken"}}""",
            ),
        )
        val device = PairDeviceRequest(
            deviceId = "9b2fd1a4-1d2e-4c37-9a55-6f0e8b3a7c11",
            name = "Pixel 9",
            platform = "android",
            appVersion = "0.1.0",
            protocolVersion = 1,
        )
        val client = BoostClient(BoostHttp(server.url("/").toString().trimEnd('/')), verification)
        val result = client.pairByCode(device, verification)
        assertEquals("confirmed", result.state)
        assertEquals(permanentToken, result.token)
        assertEquals(pairingToken, result.pairingToken)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/remote/pair/code", request.path)
        assertEquals("Bearer $verification", request.getHeader("Authorization"))
        val body = BoostJson.instance.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals(null, body["params"])
        val requestDevice = body["device"]!!.jsonObject
        assertEquals("android", requestDevice["platform"]!!.jsonPrimitive.content)
        assertEquals("1", requestDevice["protocolVersion"]!!.jsonPrimitive.content)
        server.shutdown()
    }

    @Test
    fun manualAddressSupportsLanAndPublicProxyForms() {
        val lan = ServerAddressParser.parse("192.168.1.23:18396")!!
        assertEquals("http", lan.scheme)
        assertEquals("192.168.1.23", lan.host)
        assertEquals(18396, lan.port)
        assertEquals("http://192.168.1.23:18396", lan.baseUrl)
        val publicTls = ServerAddressParser.parse("https://boost.example.com")!!
        assertEquals("https", publicTls.scheme)
        assertEquals(443, publicTls.port)
        assertEquals("https://boost.example.com", publicTls.baseUrl)
        assertEquals(18396, ServerAddressParser.parse("desktop.lan")!!.port)
        assertEquals(null, ServerAddressParser.parse("ftp://host"))
    }

    @Test
    fun phoneInitiatedPairingAndSelfUnpairUseProtocolRoutes() = runBlocking {
        val server = MockWebServer()
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        val hubId = "0f3f6e8e-6a0c-4b8c-9d1e-7b2f4a6c8d10"
        val device = PairDeviceRequest(
            deviceId = "9b2fd1a4-1d2e-4c37-9a55-6f0e8b3a7c11",
            name = "Pixel 9",
            platform = "android",
            appVersion = "0.1.0",
            protocolVersion = 1,
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"requestId":"r1","result":{"pairId":"pair1","state":"awaiting_code","expiresAt":1770000180000}}""",
            ),
        )
        val client = BoostClient(BoostHttp(base), TokenFormat.initiationToken(hubId))
        val initiated = client.pairInitiate(hubId, device)
        assertEquals("awaiting_code", initiated.state)
        val initiateRequest = server.takeRequest()
        assertEquals("/remote/pair/initiate", initiateRequest.path)
        assertEquals("Bearer " + TokenFormat.initiationToken(hubId), initiateRequest.getHeader("Authorization"))
        val initiateBody = BoostJson.instance.parseToJsonElement(initiateRequest.body.readUtf8()).jsonObject
        assertEquals(null, initiateBody["params"])
        assertEquals("android", initiateBody["device"]!!.jsonObject["platform"]!!.jsonPrimitive.content)
        assertEquals(null, initiateBody["code"])
        assertEquals(null, initiateBody["token"])

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"requestId":"r2","result":{"deviceId":"9b2fd1a4-1d2e-4c37-9a55-6f0e8b3a7c11","revoked":true}}""",
            ),
        )
        val paired = BoostClient(BoostHttp(base), permanentToken)
        val unpair = paired.unpairSelf()
        assertTrue(unpair.revoked)
        val unpairRequest = server.takeRequest()
        assertEquals("POST", unpairRequest.method)
        assertEquals("/remote/unpair", unpairRequest.path)
        assertEquals("Bearer " + permanentToken, unpairRequest.getHeader("Authorization"))
        assertEquals("{}", unpairRequest.body.readUtf8())
        server.shutdown()
    }

    @Test
    fun modelOptionsAndSelectionUseWhitelistedRpc() = runBlocking {
        val server = MockWebServer()
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"requestId":"r1","result":{"current":{"provider":"deepseek","model":"deepseek-chat"},"models":[{"provider":"deepseek","model":"deepseek-reasoner","name":"DeepSeek Reasoner","reasoningEfforts":[{"id":"low","name":"Low"},{"id":"high","name":"High"}],"defaultReasoningEffort":"high"}]}}""",
            ),
        )
        val client = BoostClient(BoostHttp(base), permanentToken)
        val options = client.sessionOptions("s_1")
        assertEquals("deepseek-chat", options.current?.model)
        assertEquals(listOf("low", "high"), options.models.single().reasoningEfforts.map { it.id })
        val optionsRequest = server.takeRequest()
        assertEquals("/remote/rpc/session.options", optionsRequest.path)
        val optionsBody = BoostJson.instance.parseToJsonElement(optionsRequest.body.readUtf8()).jsonObject
        assertEquals("s_1", optionsBody["params"]!!.jsonObject["sessionId"]!!.jsonPrimitive.content)

        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ok":true,"requestId":"r2","result":{"selected":{"provider":"deepseek","model":"deepseek-reasoner","reasoningEffort":"high"}}}""",
            ),
        )
        val selected = client.selectModel("s_1", "deepseek", "deepseek-reasoner", "high")
        assertEquals("high", selected.selected.reasoningEffort)
        val selectRequest = server.takeRequest()
        assertEquals("/remote/rpc/session.selectModel", selectRequest.path)
        val selectBody = BoostJson.instance.parseToJsonElement(selectRequest.body.readUtf8()).jsonObject
        val params = selectBody["params"]!!.jsonObject
        assertEquals("s_1", params["sessionId"]!!.jsonPrimitive.content)
        assertEquals("deepseek-reasoner", params["model"]!!.jsonPrimitive.content)
        assertEquals("high", params["reasoningEffort"]!!.jsonPrimitive.content)
        server.shutdown()
    }

    @Test
    fun sseRequestCarriesTheCursorAndTheToken() {
        val http = BoostHttp("http://192.168.1.23:18396")
        val request = http.sseRequest("s_1", "ep_1:40", permanentToken)
        assertEquals("/remote/events?sessionId=s_1", request.url.encodedPath + "?" + request.url.encodedQuery)
        assertEquals("ep_1:40", request.header("Last-Event-ID"))
        assertEquals("Bearer " + permanentToken, request.header("Authorization"))
        assertEquals("text/event-stream", request.header("Accept"))
        assertEquals("1", request.header("X-Boost-Protocol"))
    }
}
