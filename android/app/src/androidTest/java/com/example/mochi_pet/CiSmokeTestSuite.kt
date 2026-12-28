package com.example.mochi_pet

import com.example.mochi_pet.feature.home.ProviderProfilesSmokeTest
import com.example.mochi_pet.core.agent.AgentResourceSmokeTest
import com.example.mochi_pet.core.agent.context.ContextManagementDeviceTest
import com.example.mochi_pet.core.diagnostics.TelemetryDeviceTest
import com.example.mochi_pet.core.files.WorkspaceFilesDeviceTest
import com.example.mochi_pet.feature.home.RestApiSmokeTest
import com.example.mochi_pet.feature.home.TaskCenterSmokeTest
import com.example.mochi_pet.feature.home.HtmlCardSmokeTest
import com.example.mochi_pet.platform.browser.AgentBrowserSemanticSnapshotTest
import com.example.mochi_pet.platform.media.AppControlRecoverySmokeTest
import com.example.mochi_pet.platform.wake.WakeKeywordDeviceTest
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.runner.RunWith
import org.junit.runners.Suite

@RunWith(Suite::class)
@Suite.SuiteClasses(
    AgentResourceSmokeTest::class,
    ContextManagementDeviceTest::class,
    TelemetryDeviceTest::class,
    WorkspaceFilesDeviceTest::class,
    ProviderProfilesSmokeTest::class,
    RestApiSmokeTest::class,
    TaskCenterSmokeTest::class,
    HtmlCardSmokeTest::class,
    AgentBrowserSemanticSnapshotTest::class,
    AppControlRecoverySmokeTest::class,
    WakeKeywordDeviceTest::class,
)
class CiSmokeTestSuite {
    companion object {
        @JvmStatic
        @BeforeClass
        fun verifyHeapBudget() {
            val heapMiB = Runtime.getRuntime().maxMemory() / (1024 * 1024)
            android.util.Log.i("MochiSmoke", "Application max heap: $heapMiB MiB")
            assertTrue("CI emulator requires a 256 MiB app heap; actual=$heapMiB MiB. Check vm.heapSize.",
                heapMiB >= 256)
        }
    }
}
