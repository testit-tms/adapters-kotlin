package ru.testit.writers

import io.mockk.every
import io.mockk.justRun
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.junit.jupiter.api.BeforeEach
import ru.testit.Helper
import ru.testit.clients.ApiClient
import ru.testit.clients.ClientConfiguration
import ru.testit.kotlin.adaptersapi.models.AutoTestUpdateApiModel
import ru.testit.services.ResultStorage
import java.util.Optional
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HttpWriterTest {
    companion object {
        const val TEST_RUN_ID = "5819479d-e38b-40d0-9e35-c5b2dab50158"
        const val CLEAN_EXTERNAL_KEY = "org.example.tests.NestingTest.*"
        const val STALE_EXTERNAL_KEY = "\"org.example.tests.NestingTest.*"
    }

    private lateinit var config: ClientConfiguration
    private lateinit var client: ApiClient
    private lateinit var storage: ResultStorage

    @BeforeEach
    fun init() {
        config = mockk()
        client = mockk()
        storage = mockk()

        every { config.url } returns "https://example.test/"
        every { config.projectId } returns "d7defd1e-c1ed-400d-8be8-091ebfdda744"
        every { config.configurationId } returns "b09d7164-d58c-41a5-9780-89c30e0cc0c7"
        every { config.privateToken } returns "QwertyT0kentPrivate"
        every { config.testRunId } returns TEST_RUN_ID
        every { config.automaticUpdationLinksToTestCases } returns false
    }

    @Test
    fun writeClass_DoesNotRefreshExternalKey_KeepsApiValue() {
        val testResult = Helper.generateTestResult().apply {
            externalKey = CLEAN_EXTERNAL_KEY
            workItemIds = mutableListOf()
        }
        val existing = Helper.generateAutoTestApiResult(config.projectId).copy(
            externalKey = STALE_EXTERNAL_KEY,
        )
        val updateSlot = slot<AutoTestUpdateApiModel>()

        every { storage.getTestResult(Helper.TEST_UUID) } returns Optional.of(testResult)
        every { client.getAutoTestByExternalId(testResult.externalId!!) } returns existing
        justRun { client.updateAutoTest(capture(updateSlot)) }

        val writer = HttpWriter(config, client, storage)
        writer.writeClass(Helper.generateClassContainer())

        verify(exactly = 1) { client.updateAutoTest(any()) }
        assertEquals(STALE_EXTERNAL_KEY, updateSlot.captured.externalKey)
    }

    @Test
    fun writeTest_CreateWithoutFixtures_DoesNotFollowUpUpdate() {
        val testResult = Helper.generateTestResult().apply {
            externalKey = CLEAN_EXTERNAL_KEY
            workItemIds = mutableListOf()
        }
        val createdId = Helper.generateAutoTestApiResult(config.projectId).id.toString()
        val uuids = Helper.generateListUuid()
        val strUuids = uuids.map { it.toString() }

        every { client.getAutoTestByExternalId(testResult.externalId!!) } returns null
        every { client.createAutoTest(any()) } returns createdId
        every { client.getTestResultIdByExternalId(any(), any(), any()) } returns null
        every { client.sendTestResults(any(), any()) } returns strUuids

        val writer = HttpWriter(config, client, storage)
        writer.writeTest(testResult)

        verify(exactly = 1) { client.createAutoTest(any()) }
        verify(exactly = 0) { client.updateAutoTest(any()) }
    }

    @Test
    fun writeTest_WithExistingAutoTest_SendsExternalKeyOnMainUpdate() {
        val testResult = Helper.generateTestResult().apply {
            externalKey = CLEAN_EXTERNAL_KEY
        }
        val response = Helper.generateAutoTestApiResult(config.projectId).copy(
            externalKey = STALE_EXTERNAL_KEY,
        )
        val updateSlot = slot<AutoTestUpdateApiModel>()
        val uuids = Helper.generateListUuid()
        val strUuids = uuids.map { it.toString() }

        every { client.getAutoTestByExternalId(testResult.externalId!!) } returns response
        every { client.getTestResultIdByExternalId(any(), any(), any()) } returns null
        every { client.sendTestResults(any(), any()) } returns strUuids
        justRun { client.updateAutoTest(capture(updateSlot)) }
        every { client.getWorkItemsLinkedToTest(any()) } returns mutableListOf()
        justRun { client.linkAutoTestToWorkItems(any(), any()) }

        val writer = HttpWriter(config, client, storage)
        writer.writeTest(testResult)

        verify(exactly = 1) { client.updateAutoTest(any()) }
        assertEquals(CLEAN_EXTERNAL_KEY, updateSlot.captured.externalKey)
        assertNull(updateSlot.captured.id)
    }
}
