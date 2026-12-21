package com.example.mochi_pet.core.memory

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.mochi_pet.core.channels.ConversationSource
import com.example.mochi_pet.core.channels.ConversationTaskStatus
import com.example.mochi_pet.core.channels.RoomConversationTaskStore
import com.example.mochi_pet.core.database.MochiDatabase
import com.example.mochi_pet.core.database.dao.AgentMemoryDao
import com.example.mochi_pet.core.database.entity.AgentMemoryEntity
import com.example.mochi_pet.core.settings.ApiKeyCipher
import com.example.mochi_pet.core.settings.EncryptedSecret
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AgentMemoryRepositoryTest {
    private lateinit var database: MochiDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(
            context,
            MochiDatabase::class.java,
        ).build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `follow-up searches even the newest messages but never repeats original hits or neighbors`() = runBlocking {
        val dao = database.agentMemoryDao()
        dao.insertAll(listOf(
            memory("a", "user", "hotel booking", 1).copy(taskId = "original"),
            memory("b", "assistant", "booking received", 2).copy(taskId = "original"),
            memory("c", "user", "hotel preference", 3),
            memory("d", "assistant", "near the station", 4),
        ))
        val recording = RecordingMemoryDao(dao)
        val repository = RoomAgentMemoryRepository(recording)
        val context = repository.loadFollowUpContext("hotel", "original")

        assertTrue(context.recentMessages.isEmpty())
        assertTrue(context.recentConversation.isEmpty())
        assertEquals(listOf("c"), recording.searchResults.flatten().map { it.id })
        assertEquals(listOf("User: (from unknown) hotel preference", "Mochi: near the station"),
            context.recalledLines.map { it.substringAfter("] ") })
        assertTrue(repository.loadFollowUpContext("unrelated", "original").recalledLines.isEmpty())
    }

    @Test
    fun `only confirmed local failures produce transient adjacent history markers`() = runBlocking {
        val dao = database.agentMemoryDao()
        val repository = RoomAgentMemoryRepository(dao)
        val tasks = taskStore()
        val local = ConversationSource()
        val failed = tasks.admit("parcel", local, imageId = "00000000-0000-0000-0000-000000000001")
        tasks.updateStatus(failed.id, ConversationTaskStatus.FAILED, error = "private diagnostic")
        dao.insertMemoryRows(listOf(checkNotNull(dao.taskInput(failed.id)).copy(id = "duplicate")))
        val interrupted = tasks.admit("transfer", local)
        tasks.updateStatus(interrupted.id, ConversationTaskStatus.INTERRUPTED)
        tasks.admit("queued", local)
        tasks.updateStatus(tasks.admit("running", local).id, ConversationTaskStatus.RUNNING)
        tasks.updateStatus(tasks.admit("cancelled", local).id, ConversationTaskStatus.CANCELLED)
        for (source in listOf(
            ConversationSource(connectionId = "channel", platform = "wechat", messageId = "remote"),
            ConversationSource(conversationId = "another"),
            ConversationSource(messageId = "follow-up:background"),
        )) {
            tasks.updateStatus(tasks.admit("not local input", source).id, ConversationTaskStatus.FAILED)
        }
        val history = repository.observeHistory().first()
        val messages = repository.loadLocalContext("retry", 20).recentMessages
        assertEquals(listOf("user", "assistant", "user", "assistant"), messages.map { it.role })
        assertEquals(setOf("(from local) parcel\n[Historical image omitted; do not claim to see it.]",
            "(from local) transfer"), messages.filter { it.role == "user" }.map { it.content }.toSet())
        assertTrue(messages.filter { it.role == "assistant" }.all { it.content == "该 query 中断，操作结果未知。" })
        assertTrue(messages.all { it.contentParts == null })
        assertEquals(history, repository.observeHistory().first())
        assertTrue(repository.loadContext("parcel", 20).recentMessages.isEmpty())
        assertTrue(repository.loadFollowUpContext("parcel", "other").recalledLines.isEmpty())
    }

    @Test
    fun `local history drops an entire failure pair at the boundary and skips tasks with final replies`() = runBlocking {
        val tasks = taskStore()
        val failed = tasks.admit("parcel", ConversationSource())
        tasks.updateStatus(failed.id, ConversationTaskStatus.FAILED)
        val dao = database.agentMemoryDao()
        val repository = RoomAgentMemoryRepository(dao)
        dao.insertAll(listOf(memory("newer", "assistant", "newer answer", 2)))
        assertEquals(listOf("newer answer"), repository.loadLocalContext("retry", 1).recentMessages.map { it.content })
        assertEquals(3, repository.loadLocalContext("retry", 2).recentMessages.size)
        dao.insertAll(listOf(memory("reply", "assistant", "final answer", 3).copy(taskId = failed.id)))
        assertEquals(listOf("newer answer", "final answer"),
            repository.loadLocalContext("retry", 2).recentMessages.map { it.content })
    }

    private fun taskStore() = RoomConversationTaskStore(database, object : ApiKeyCipher {
        override fun encrypt(plaintext: String): EncryptedSecret = error("Unexpected reply context")
        override fun decrypt(secret: EncryptedSecret): String = error("Unexpected reply context")
    }, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC))

    @Test
    fun `history exposes image references but model history and recall never load image bytes`() = runBlocking {
        val dao = database.agentMemoryDao()
        dao.insertAll(listOf(memory("image-user", "user", "A test image", 1).copy(imageId = "private-image-id")))
        dao.insertMemoryRows(listOf(memory("camera-photo", "assistant", "[Image]", 2).copy(
            type = "image_msg", imageId = "camera-image-id",
        )))
        val repository = RoomAgentMemoryRepository(dao)
        assertEquals(listOf("private-image-id", "camera-image-id"), repository.observeHistory().first().map { it.imageId })
        val context = repository.loadContext("test image", 1)
        assertEquals(1, context.recentMessages.size)
        assertTrue(context.recentMessages.single().content.orEmpty().contains("Historical image omitted"))
        assertTrue(context.recentMessages.all { it.contentParts == null })
        assertTrue(context.recentMessages.none { it.content.orEmpty().contains("private-image-id") })
    }

    @Test
    fun `history preserves scheduled origin on both messages without tagging ordinary turns`() = runBlocking {
        val repository = RoomAgentMemoryRepository(database.agentMemoryDao())
        repository.saveScheduledTurn("scheduled-run", "Scheduled request", "Scheduled reply")
        repository.saveTurn("Ordinary request", "Ordinary reply")

        val history = repository.observeHistory().first()

        assertEquals(listOf("user", "assistant", "user", "assistant"), history.map { it.role })
        assertEquals(listOf("scheduled-run", "scheduled-run", null, null), history.map { it.sourceRunId })
        assertTrue(history.all { it.taskId == null && it.sourceConnectionId == null })

        val context = repository.loadContext("Scheduled", 1)
        assertEquals(listOf("(from unknown) Ordinary request", "Ordinary reply"), context.recentMessages.map { it.content })
        assertEquals(listOf("User: (from scheduled) Scheduled request", "Mochi: Scheduled reply"),
            context.recalledLines.map { it.substringAfter("] ") })
        assertEquals(history, repository.observeHistory().first())
    }

    @Test
    fun `recent and recalled assistant text stays unprefixed while user source and image notice survive`() = runBlocking {
        val dao = database.agentMemoryDao()
        val rows = listOf(
            memory("old-user", "user", "Travel plan", 1).copy(sourcePlatform = "local"),
            memory("old-assistant", "assistant", "Travel suggestion", 2).copy(sourcePlatform = "local"),
            memory("recent-user", "user", "Current request", 3).copy(sourcePlatform = "WECHAT"),
            memory("recent-assistant", "assistant", "Current answer", 4).copy(sourcePlatform = "WECHAT", imageId = "image"),
        )
        dao.insertAll(rows)
        val repository = RoomAgentMemoryRepository(dao)
        val history = repository.observeHistory().first()
        val context = repository.loadContext("Travel", 1)

        assertEquals(listOf("(from wechat) Current request",
            "Current answer\n[Historical image omitted; do not claim to see it.]"), context.recentMessages.map { it.content })
        assertEquals(listOf("User: (from local) Travel plan", "Mochi: Travel suggestion"),
            context.recalledLines.map { it.substringAfter("] ") })
        assertEquals(rows.map { it.content }, history.map { it.content })
        assertEquals(rows.map { it.sourcePlatform }, history.map { it.sourcePlatform })
        assertEquals(history, repository.observeHistory().first())
    }

    @Test
    fun `direct SQLite search excludes recent window and keeps neighbors`() =
        runBlocking {
            val dao = database.agentMemoryDao()
            dao.insertAll(
                listOf(
                    memory("1", "user", "我准备去杭州旅行", 1),
                    memory("2", "assistant", "可以先安排西湖路线", 2),
                    memory("3", "user", "住宿希望靠近地铁", 3),
                    memory("4", "assistant", "武林广场交通方便", 4),
                    memory("5", "user", "今天只聊晚饭", 5),
                    memory("6", "assistant", "可以吃面条", 6),
                ),
            )
            val repository = RoomAgentMemoryRepository(
                dao = dao,
                promptZone = ZoneId.of("Asia/Shanghai"),
            )

            val context = repository.loadContext(
                query = "杭州的旅行安排",
                recentTurns = 1,
            )

            assertEquals(
                listOf("user", "assistant"),
                context.recentMessages.map { it.role },
            )
            assertTrue(
                context.recalledLines.any { it.contains("杭州旅行") },
            )
            assertTrue(
                context.recalledLines.any { it.contains("西湖路线") },
            )
            assertEquals(
                "- [1970-01-01 08:00:00] " +
                    "User: (from unknown) 我准备去杭州旅行",
                context.recalledLines.first(),
            )
            assertTrue(
                context.recalledLines.none { it.contains("今天只聊晚饭") },
            )
        }

    @Test
    fun `tokenization preserves mixed Latin Han and numeric runs`() {
        val terms = memoryTerms("Mochi上海8月旅行")

        assertTrue(
            "Unexpected terms: $terms",
            listOf("mochi", "上海", "8", "旅行", "月").all(terms::contains),
        )
        assertEquals(terms.size, terms.distinct().size)
    }

    @Test
    fun `candidate lookup omits broad unigrams when specific terms exist`() {
        val lookupTerms = MemoryLexicalSearch.candidateLookupTerms(
            memoryTerms("杭州旅行"),
        )

        assertTrue("杭州" in lookupTerms)
        assertTrue("旅行" in lookupTerms)
        assertTrue(lookupTerms.none { it.length == 1 })
    }

    @Test
    fun `transactional FTS index recalls mixed language memory`() =
        runBlocking {
            val dao = database.agentMemoryDao()
            dao.insertAll(
                listOf(
                    memory(
                        id = "mixed",
                        role = "user",
                        content = "Mochi上海旅行",
                        timestamp = 1,
                    ),
                    memory("2", "assistant", "先看看外滩", 2),
                    memory("3", "user", "今天吃什么", 3),
                    memory("4", "assistant", "可以吃面条", 4),
                ),
            )
            val repository = RoomAgentMemoryRepository(dao = dao)

            val context = repository.loadContext(
                query = "Mochi",
                recentTurns = 1,
            )

            assertTrue(
                context.recalledLines.any { it.contains("Mochi上海旅行") },
            )
        }

    @Test
    fun `FTS excludes recent IDs before filling the candidate limit`() =
        runBlocking {
            val dao = database.agentMemoryDao()
            dao.insertAll(
                (1..260).map {
                    memory("$it", "user", "hotel reservation $it", it.toLong())
                },
            )
            val excluded = (161..260).map(Int::toString)

            val candidates = dao.search(
                matchQuery = "\"hotel\"",
                excludedIds = excluded,
                limit = 150,
            )

            assertEquals((160 downTo 11).map(Int::toString), candidates.map { it.id })
        }

    @Test
    fun `old joint matches survive more than 150 newer partial matches`() =
        runBlocking {
            val dao = database.agentMemoryDao()
            dao.insertAll(
                listOf(memory("old", "user", "hotel reservation confirmed", 1)) +
                    (2..172).map {
                        memory("$it", "user", "train reservation $it", it.toLong())
                    } +
                    listOf(
                        memory("recent-user", "user", "dinner", 200),
                        memory("recent-assistant", "assistant", "noodles", 201),
                    ),
            )
            val recordingDao = RecordingMemoryDao(dao)

            val context = RoomAgentMemoryRepository(recordingDao).loadContext(
                query = "hotel reservation",
                recentTurns = 1,
            )

            assertTrue(context.recalledLines.any { it.contains("hotel reservation confirmed") })
            assertEquals(listOf(1, 149), recordingDao.searchResults.map { it.size })
            assertEquals(
                150,
                recordingDao.searchResults.flatten().map { it.id }.distinct().size,
            )
            assertEquals("172", recordingDao.searchResults.last().first().id)
            assertEquals(1, recordingDao.neighborReads)
        }

    @Test
    fun `joint Chinese lookup does not require synthetic cross word bigrams`() =
        runBlocking {
            val dao = database.agentMemoryDao()
            dao.insertAll(
                listOf(memory("old", "user", "酒店靠近杭州西湖", 1)) +
                    (2..172).map {
                        memory("$it", "user", "杭州天气晴朗", it.toLong())
                    } +
                    listOf(
                        memory("recent-user", "user", "晚饭吃什么", 200),
                        memory("recent-assistant", "assistant", "吃面条", 201),
                    ),
            )
            val recordingDao = RecordingMemoryDao(dao)

            val context = RoomAgentMemoryRepository(recordingDao).loadContext(
                query = "杭州酒店",
                recentTurns = 1,
            )

            assertEquals(listOf("old"), recordingDao.searchResults.first().map { it.id })
            assertTrue(context.recalledLines.any { it.contains("酒店靠近杭州西湖") })
        }

    @Test
    fun `full preferred pool skips broad lookup`() =
        runBlocking {
            val dao = database.agentMemoryDao()
            dao.insertAll(
                (1..170).map {
                    memory("$it", "user", "hotel reservation $it", it.toLong())
                },
            )
            val recordingDao = RecordingMemoryDao(dao)

            RoomAgentMemoryRepository(recordingDao).loadContext(
                query = "hotel reservation",
                recentTurns = 1,
            )

            assertEquals(1, recordingDao.searchResults.size)
            assertEquals(
                (168 downTo 19).map(Int::toString),
                recordingDao.searchResults.single().map { it.id },
            )
        }

    @Test
    fun `five hits expand only one neighbor each side in one read`() =
        runBlocking {
            val dao = database.agentMemoryDao()
            dao.insertAll(
                (0..5).flatMap { block ->
                    (0..4).map { offset ->
                        memory(
                            id = "$block-$offset",
                            role = if (offset % 2 == 0) "user" else "assistant",
                            content = if (offset == 2) "needle $block" else "context $block-$offset",
                            timestamp = (block * 5 + offset).toLong(),
                        )
                    }
                } +
                    listOf(
                        memory("recent-user", "user", "dinner", 100),
                        memory("recent-assistant", "assistant", "noodles", 101),
                    ),
            )
            val recordingDao = RecordingMemoryDao(dao)

            val context = RoomAgentMemoryRepository(recordingDao).loadContext(
                query = "needle",
                recentTurns = 1,
            )

            assertEquals(
                (1..5).flatMap { block ->
                    listOf("context $block-1", "(from unknown) needle $block", "context $block-3")
                },
                context.recalledLines.map { it.substringAfter(": ", "") },
            )
            assertEquals(1, recordingDao.searchResults.size)
            assertEquals(1, recordingDao.neighborReads)
        }

    @Test
    fun `overlapping windows deduplicate and do not repeat recent boundary`() =
        runBlocking {
            val dao = database.agentMemoryDao()
            dao.insertAll(
                listOf(
                    memory("1", "user", "context", 1),
                    memory("2", "assistant", "hotel first", 2),
                    memory("3", "user", "hotel second", 3),
                    memory("4", "user", "hotel recent", 4),
                    memory("5", "assistant", "recent response", 5),
                ),
            )

            val context = RoomAgentMemoryRepository(dao).loadContext(
                query = "hotel",
                recentTurns = 1,
            )

            assertEquals(
                listOf("(from unknown) context", "hotel first", "(from unknown) hotel second"),
                context.recalledLines.map { it.substringAfter(": ", "") },
            )
            assertEquals(
                listOf("(from unknown) hotel recent", "recent response"),
                context.recentMessages.map { it.content },
            )
        }

    @Test
    fun `empty query and no matches do not read neighbors`() =
        runBlocking {
            val recordingDao = RecordingMemoryDao(database.agentMemoryDao())
            val repository = RoomAgentMemoryRepository(recordingDao)

            assertTrue(repository.loadContext("?!", 1).recalledLines.isEmpty())
            assertTrue(recordingDao.searchResults.isEmpty())
            assertTrue(repository.loadContext("hotel reservation", 1).recalledLines.isEmpty())
            assertEquals(listOf(0, 0), recordingDao.searchResults.map { it.size })
            assertEquals(0, recordingDao.neighborReads)
        }

    @Test
    fun `ranking favors complete phrase over newer partial matches`() {
        val exact = memory(
            id = "exact",
            role = "user",
            content = "我的上海旅行计划包括外滩",
            timestamp = 1,
        )
        val partial = memory(
            id = "partial",
            role = "user",
            content = "上海今天天气很好",
            timestamp = 2,
        )

        val ranked = MemoryLexicalSearch.rank(
            query = "上海旅行计划",
            queryTerms = memoryTerms("上海旅行计划"),
            candidates = listOf(partial, exact),
        )
        assertEquals("exact", ranked.first().id)
    }

    @Test
    fun `ranking removes candidates without a lexical match`() {
        val ranked = MemoryLexicalSearch.rank(
            query = "上海旅行",
            queryTerms = memoryTerms("上海旅行"),
            candidates = listOf(
                memory(
                    id = "unrelated",
                    role = "user",
                    content = "今天晚饭吃面条",
                    timestamp = 1,
                ),
            ),
        )

        assertTrue(ranked.isEmpty())
    }

    @Test
    fun `ranking handles Chinese English mixed names and dates`() {
        val cases = listOf(
            RankingCase(
                query = "上海的旅行安排",
                expectedId = "chinese",
                candidates = listOf(
                    memory("chinese", "user", "上海旅行安排包括外滩", 1),
                    memory("chinese-noise", "user", "上海今天会下雨", 2),
                ),
            ),
            RankingCase(
                query = "hotel reservation",
                expectedId = "english",
                candidates = listOf(
                    memory(
                        "english",
                        "user",
                        "The hotel reservation is near the station",
                        1,
                    ),
                    memory(
                        "english-noise",
                        "user",
                        "The train reservation is confirmed",
                        2,
                    ),
                ),
            ),
            RankingCase(
                query = "Mochi上海",
                expectedId = "mixed",
                candidates = listOf(
                    memory("mixed", "user", "Mochi上海旅行计划", 1),
                    memory("mixed-noise", "user", "Mochi今天休息", 2),
                ),
            ),
            RankingCase(
                query = "小王",
                expectedId = "name",
                candidates = listOf(
                    memory("name", "user", "周末和小王吃饭", 1),
                    memory("name-noise", "user", "周末在家吃饭", 2),
                ),
            ),
            RankingCase(
                query = "8月12日",
                expectedId = "date",
                candidates = listOf(
                    memory("date", "user", "8月12日去杭州", 1),
                    memory("date-noise", "user", "12月8日去杭州", 2),
                ),
            ),
        )

        cases.forEach { case ->
            val ranked = MemoryLexicalSearch.rank(
                query = case.query,
                queryTerms = memoryTerms(case.query),
                candidates = case.candidates,
            )

            assertEquals(case.query, case.expectedId, ranked.first().id)
        }
    }

    private fun memory(
        id: String,
        role: String,
        content: String,
        timestamp: Long,
    ): AgentMemoryEntity =
        AgentMemoryEntity(
            id = id,
            turnId = "turn-$timestamp",
            role = role,
            type = "${role}_msg",
            content = content,
            searchText = searchableMemoryText(content),
            createdAtEpochMillis = timestamp,
        )
    private data class RankingCase(
        val query: String,
        val expectedId: String,
        val candidates: List<AgentMemoryEntity>,
    )

    private class RecordingMemoryDao(
        private val delegate: AgentMemoryDao,
    ) : AgentMemoryDao by delegate {
        val searchResults = mutableListOf<List<AgentMemoryEntity>>()
        var neighborReads = 0
            private set

        override suspend fun search(
            matchQuery: String,
            excludedIds: Collection<String>,
            limit: Int,
        ): List<AgentMemoryEntity> =
            delegate.search(matchQuery, excludedIds, limit).also(searchResults::add)

        override suspend fun listNeighbors(hitIds: List<String>): List<AgentMemoryEntity> {
            neighborReads++
            return delegate.listNeighbors(hitIds)
        }
    }
}
