package com.example.mochi_pet.core.channels

import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ChannelAttachmentsTest {
    private val directory = File("build/channel-media-${UUID.randomUUID()}").apply { mkdirs() }
    private val credentials = ChannelCredentials("account", "fixture-secret", "fixture-token")
    private fun connection(kind: ChannelKind) = ChannelConnection("connection", "My channel", kind, "account", "owner", true)
    private val message = ChannelInbound("connection", "message", "owner", "owner", "send", "fixture-context")
    private fun file(name: String, mime: String, text: String = "<!doctype html><p>你好</p>"): ChannelFile {
        val source = File(directory, name).apply { writeText(text) }
        val hash = MessageDigest.getInstance("SHA-256").digest(source.readBytes()).joinToString("") { "%02x".format(it) }
        return ChannelFile(name, mime, source, hash)
    }

    @After fun cleanup() { directory.deleteRecursively() }

    @Test fun `WeChat HTML follows official encrypted file upload then claimed file message`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"upload_full_url":"${server.url("/cdn-upload")}"}"""))
            server.enqueue(MockResponse().setHeader("x-encrypted-param", "fixture-download").setBody(""))
            server.enqueue(MockResponse().setBody("""{"ret":0,"message_id":"ack"}"""))
            val file = file("report.html", "text/html")
            var claimed = false
            WeChatChannel(OkHttpClient(), server.url("/"), true).sendFile(
                connection(ChannelKind.WECHAT), credentials, message, file, "delivery",
            ) {
                assertEquals(2, server.requestCount)
                claimed = true
            }
            assertTrue(claimed)
            val prepare = server.takeRequest()
            assertEquals("/ilink/bot/getuploadurl", prepare.path)
            val preparation = parseObject(prepare.body.readUtf8())
            assertEquals(3, preparation.number("media_type"))
            assertEquals("owner", preparation.string("to_user_id"))
            val key = weChatMediaKey(preparation.string("aeskey"), "")
            val upload = server.takeRequest()
            assertNull(upload.getHeader("Authorization"))
            val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
            }
            assertArrayEquals(file.file.readBytes(), cipher.doFinal(upload.body.readByteArray()))
            val send = server.takeRequest()
            assertEquals("/ilink/bot/sendmessage", send.path)
            val envelope = parseObject(send.body.readUtf8()).obj("msg")
            assertEquals("owner", envelope.string("to_user_id"))
            assertEquals("fixture-context", envelope.string("context_token"))
            val item = (envelope["item_list"] as JsonArray).single().jsonObject
            assertEquals(4, item.number("type"))
            assertEquals("report.html", item.obj("file_item").string("file_name"))
            assertEquals(file.file.length().toString(), item.obj("file_item").string("len"))
            assertEquals("fixture-download", item.obj("file_item").obj("media").string("encrypt_query_param"))
            assertEquals(3, server.requestCount)
        }
    }

    @Test fun `WeChat mixed text image and file remain one owner bound input and decrypt both key encodings`() = runBlocking {
        MockWebServer().use { server ->
            val key = ByteArray(16) { it.toByte() }
            val raw = Base64.getEncoder().encodeToString(key)
            val hex = Base64.getEncoder().encodeToString(key.joinToString("") { "%02x".format(it) }.toByteArray())
            val event = parseObject("""{"message_type":1,"message_state":2,"from_user_id":"owner",
                "to_user_id":"account","message_id":"message","context_token":"context",
                "item_list":[{"type":1,"text_item":{"text":"compare"}},
                {"type":2,"image_item":{"media":{"aes_key":"$raw","full_url":"${server.url("/image")}"}}},
                {"type":4,"file_item":{"file_name":"report.txt","media":{"aes_key":"$hex","full_url":"${server.url("/file")}"}}}]}""")
            val transport = WeChatChannel(OkHttpClient(), server.url("/"), true)
            val inbound = transport.decodeWithAttachments(connection(ChannelKind.WECHAT), event)!!
            assertEquals("compare", inbound.text)
            assertEquals(listOf(true, false), inbound.attachments.map { it.image })
            assertNull(inbound.attachmentError)
            for ((index, attachment) in inbound.attachments.withIndex()) {
                val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding").apply {
                    init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
                }
                server.enqueue(MockResponse().setBody(Buffer().write(cipher.doFinal("payload-$index".toByteArray()))))
                val output = ByteArrayOutputStream()
                attachment.download(output)
                assertEquals("payload-$index", output.toString())
                assertNull(server.takeRequest().getHeader("Authorization"))
            }
            assertNull(transport.decodeWithAttachments(connection(ChannelKind.WECHAT),
                JsonObject(event + ("from_user_id" to JsonPrimitive("stranger")))))
            val items = event["item_list"] as JsonArray
            val tooMany = transport.decodeWithAttachments(connection(ChannelKind.WECHAT),
                JsonObject(event + ("item_list" to JsonArray(items + items[1]))))!!
            assertNotNull(tooMany.attachmentError)
            assertTrue(tooMany.attachments.isEmpty())
        }
    }

    @Test fun `Feishu uploads HTML as stream before exact original-message file reply`() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("""{"code":0,"tenant_access_token":"fixture"}"""))
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"file_key":"file-key"}}"""))
            server.enqueue(MockResponse().setBody("""{"code":0,"data":{"message_id":"sent"}}"""))
            var claimed = false
            FeishuChannel(OkHttpClient(), server.url("/")).sendFile(connection(ChannelKind.FEISHU),
                credentials, message, file("report.html", "text/html"), "delivery") {
                assertEquals(2, server.requestCount); claimed = true
            }
            assertTrue(claimed)
            server.takeRequest()
            val upload = server.takeRequest()
            assertEquals("/open-apis/im/v1/files", upload.path)
            val multipart = upload.body.readUtf8()
            assertTrue(multipart.contains("stream"))
            assertTrue(multipart.contains("report.html"))
            val request = server.takeRequest()
            assertEquals("/open-apis/im/v1/messages/message/reply", request.path)
            val reply = parseObject(request.body.readUtf8())
            assertEquals("file-key", parseObject(reply.string("content")).string("file_key"))
            assertEquals("delivery", reply.string("uuid"))
        }
    }

    @Test fun `DingTalk sends supported files using bot API and rejects HTML before network`() = runBlocking {
        MockWebServer().use { server ->
            val transport = DingTalkChannel(OkHttpClient(), server.url("/"))
            assertTrue(runCatching {
                transport.sendFile(connection(ChannelKind.DINGTALK), credentials, message, file("report.html", "text/html"), "delivery") {}
            }.exceptionOrNull()?.message?.startsWith("UNSUPPORTED_FORMAT:") == true)
            assertEquals(0, server.requestCount)
            server.enqueue(MockResponse().setBody("""{"accessToken":"fixture"}"""))
            server.enqueue(MockResponse().setBody("""{"errcode":0,"media_id":"media-id"}"""))
            server.enqueue(MockResponse().setBody("""{"processQueryKey":"ack"}"""))
            transport.sendFile(connection(ChannelKind.DINGTALK), credentials, message,
                file("report.pdf", "application/pdf", "synthetic storage-only document"), "delivery") {}
            assertEquals("/v1.0/oauth2/accessToken", server.takeRequest().path)
            assertEquals("/media/upload", server.takeRequest().requestUrl!!.encodedPath)
            val send = server.takeRequest()
            assertEquals("/v1.0/robot/oToMessages/batchSend", send.path)
            val request = parseObject(send.body.readUtf8())
            assertEquals("sampleFile", request.string("msgKey"))
            assertEquals("[\"owner\"]", request["userIds"].toString())
            assertEquals("media-id", parseObject(request.string("msgParam")).string("mediaId"))
        }
    }

    @Test fun `Feishu and DingTalk file ingress use authenticated resource APIs without leaking tokens to CDN`() = runBlocking {
        MockWebServer().use { server ->
            val fs = parseObject("""{"header":{"event_type":"im.message.receive_v1","app_id":"account"},
                "event":{"sender":{"sender_type":"user","sender_id":{"open_id":"owner"}},
                "message":{"chat_type":"p2p","message_type":"file","message_id":"message","chat_id":"chat",
                "content":"{\"file_key\":\"key\",\"file_name\":\"data.csv\"}"}}}""")
            server.enqueue(MockResponse().setBody("""{"code":0,"tenant_access_token":"fixture"}"""))
            server.enqueue(MockResponse().setBody("one,two"))
            val input = FeishuChannel(OkHttpClient(), server.url("/"))
                .decodeWithAttachments(connection(ChannelKind.FEISHU), credentials, fs)!!
            val output = ByteArrayOutputStream()
            input.attachments.single().download(output)
            assertEquals("one,two", output.toString())
            server.takeRequest()
            assertEquals("/open-apis/im/v1/messages/message/resources/key?type=file", server.takeRequest().path)
            val dt = parseObject("""{"conversationType":"1","senderStaffId":"owner","senderId":"human",
                "chatbotUserId":"bot","robotCode":"account","msgId":"message","conversationId":"chat",
                "sessionWebhook":"${server.url("/reply")}","msgtype":"file",
                "content":{"downloadCode":"code","fileName":"data.csv"}}""")
            server.enqueue(MockResponse().setBody("""{"accessToken":"fixture"}"""))
            server.enqueue(MockResponse().setBody("""{"downloadUrl":"${server.url("/download")}"}"""))
            server.enqueue(MockResponse().setBody("three,four"))
            val incoming = DingTalkChannel(OkHttpClient(), server.url("/"))
                .decodeWithAttachments(connection(ChannelKind.DINGTALK), credentials, dt)!!
            val bytes = ByteArrayOutputStream()
            incoming.attachments.single().download(bytes)
            assertEquals("three,four", bytes.toString())
            server.takeRequest()
            assertEquals("/v1.0/robot/messageFiles/download", server.takeRequest().path)
            assertNull(server.takeRequest().getHeader("x-acs-dingtalk-access-token"))
        }
    }
}
