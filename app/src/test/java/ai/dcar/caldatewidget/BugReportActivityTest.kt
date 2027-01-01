package ai.dcar.caldatewidget

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.EditText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.switchmaterial.SwitchMaterial
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import androidx.work.testing.WorkManagerTestInitHelper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BugReportActivityTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun setup() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    @Test
    fun `activity initializes correctly`() {
        val intent = Intent(context, BugReportActivity::class.java)
        ActivityScenario.launch<BugReportActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                assertNotNull(activity)
                
                val etDesc = activity.findViewById<EditText>(R.id.et_description)
                val switchSys = activity.findViewById<SwitchMaterial>(R.id.switch_system_info)
                val switchLogs = activity.findViewById<SwitchMaterial>(R.id.switch_app_logs)
                val btnSubmit = activity.findViewById<Button>(R.id.btn_submit_report)
                val btnCopy = activity.findViewById<Button>(R.id.btn_copy_report)

                assertNotNull(etDesc)
                assertNotNull(switchSys)
                assertNotNull(switchLogs)
                assertNotNull(btnSubmit)
                assertNotNull(btnCopy)

                assertTrue(switchSys.isChecked)
                assertTrue(switchLogs.isChecked)
            }
        }
    }

    @Test
    fun `report body includes diagnostics and logs without ampersand in section headers`() {
        val intent = Intent(context, BugReportActivity::class.java)
        ActivityScenario.launch<BugReportActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                val btnSubmit = activity.findViewById<Button>(R.id.btn_submit_report)
                val btnCopy = activity.findViewById<Button>(R.id.btn_copy_report)

                // Wait for background diagnostics loader thread to post back to main looper
                val deadline = System.currentTimeMillis() + 5_000
                while (!btnSubmit.isEnabled && System.currentTimeMillis() < deadline) {
                    shadowOf(Looper.getMainLooper()).idle()
                    Thread.sleep(20)
                }
                shadowOf(Looper.getMainLooper()).idle()

                assertTrue("Submit button should be enabled after diagnostics load", btnSubmit.isEnabled)
                assertTrue("Copy button should be enabled after diagnostics load", btnCopy.isEnabled)

                val etDesc = activity.findViewById<EditText>(R.id.et_description)
                etDesc.setText("Sample bug description")
                btnCopy.performClick()

                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val report = clipboard.primaryClip?.getItemAt(0)?.text?.toString() ?: ""

                assertTrue(report.contains("Sample bug description"))
                assertTrue(report.contains(BugReportActivity.HEADER_SYSTEM_DIAGNOSTICS))
                assertTrue(report.contains("App Package: ${activity.packageName}"))
                assertTrue(report.contains("=== LAST RECORDED CRASH ==="))
                assertTrue(report.contains("=== RECENT APP LOGS ==="))
                assertFalse(
                    "Section headers must not contain '&' which breaks mailto clients like BlueMail",
                    report.contains("=== SYSTEM & DIAGNOSTICS ===")
                )
            }
        }
    }
}
