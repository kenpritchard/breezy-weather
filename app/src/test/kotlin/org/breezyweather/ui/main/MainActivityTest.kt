/*
 * This file is part of Breezy Weather.
 *
 * Breezy Weather is free software: you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as published by the
 * Free Software Foundation, version 3 of the License.
 *
 * Breezy Weather is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General Public
 * License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Breezy Weather. If not, see <https://www.gnu.org/licenses/>.
 */

package org.breezyweather.ui.main

import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.core.util.Consumer
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import org.breezyweather.BreezyWeather
import org.breezyweather.common.utils.helpers.IntentHelper
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.util.concurrent.CopyOnWriteArrayList

class MainActivityTest {

    private lateinit var activity: MainActivity
    private lateinit var viewModel: MainActivityViewModel
    private lateinit var appInstance: BreezyWeather

    @BeforeEach
    fun setUp() {
        mockkObject(IntentHelper)
        every { IntentHelper.startAlertActivity(any(), any(), any()) } just runs
        every { IntentHelper.startAlertActivity(any(), any()) } just runs
        every { IntentHelper.startDailyWeatherActivity(any(), any(), any(), any()) } just runs
        every { IntentHelper.startDailyWeatherActivity(any(), any(), any()) } just runs

        appInstance = mockk(relaxed = true)
        every { appInstance.debugMode } returns false
        mockkObject(BreezyWeather.Companion)
        every { BreezyWeather.instance } returns appInstance

        viewModel = mockk(relaxed = true)
        activity = mockk(relaxed = true)

        // Inject private viewModel field so ACTION_VIEW can be exercised without onCreate()
        MainActivity::class.java.getDeclaredField("viewModel").apply {
            isAccessible = true
            set(activity, viewModel)
        }

        // Initialize ComponentActivity's listener list so super.onNewIntent() runs cleanly on Objenesis mock
        ComponentActivity::class.java.getDeclaredField("onNewIntentListeners").apply {
            isAccessible = true
            set(activity, CopyOnWriteArrayList<Consumer<Intent>>())
        }

        // Run the real consumeIntentAction() and onNewIntent() implementations on the partial mock
        every { activity["consumeIntentAction"](any<Intent>()) } answers { callOriginal() }
        every { activity["onNewIntent"](any<Intent>()) } answers { callOriginal() }
    }

    @AfterEach
    fun tearDown() {
        unmockkAll()
    }

    private fun invokeOnNewIntent(intent: Intent) {
        val method = MainActivity::class.java.getDeclaredMethod("onNewIntent", Intent::class.java)
        method.isAccessible = true
        method.invoke(activity, intent)
    }

    private fun invokeConsumeIntentAction(intent: Intent) {
        val method = MainActivity::class.java.getDeclaredMethod("consumeIntentAction", Intent::class.java)
        method.isAccessible = true
        method.invoke(activity, intent)
    }

    private fun fakeIntent(
        action: String?,
        extras: Map<String, Any?> = emptyMap(),
        data: Uri? = null,
        flags: Int = 0,
    ): Intent {
        var currentAction = action
        val currentExtras = extras.toMutableMap()
        var currentData = data

        return mockk<Intent>(relaxed = true).apply {
            every { this@apply.action } answers { currentAction }
            every { setAction(any()) } answers {
                currentAction = firstArg()
                this@apply
            }
            every { getStringExtra(any()) } answers { currentExtras[firstArg()] as? String }
            every { getIntExtra(any(), any()) } answers { (currentExtras[firstArg()] as? Int) ?: secondArg() }
            every { removeExtra(any()) } answers { currentExtras.remove(firstArg()) }
            every { this@apply.data } answers { currentData }
            every { setData(any()) } answers {
                currentData = firstArg()
                this@apply
            }
            every { this@apply.flags } returns flags
        }
    }

    @Test
    fun `consumeIntentAction with ACTION_SHOW_ALERTS clears action and does not reopen alerts on second call`() {
        val intent = fakeIntent(
            action = MainActivity.ACTION_SHOW_ALERTS,
            extras = mapOf(
                MainActivity.KEY_MAIN_ACTIVITY_LOCATION_FORMATTED_ID to "san_diego",
                MainActivity.KEY_MAIN_ACTIVITY_ALERT_ID to "alert_123"
            )
        )

        invokeConsumeIntentAction(intent)
        invokeConsumeIntentAction(intent)

        verify(exactly = 1) { IntentHelper.startAlertActivity(activity, "san_diego", "alert_123") }
        intent.action shouldBe null
        intent.getStringExtra(MainActivity.KEY_MAIN_ACTIVITY_ALERT_ID) shouldBe null
    }

    @Test
    fun `consumeIntentAction with ACTION_SHOW_DAILY_FORECAST clears action and skips repeat`() {
        val intent = fakeIntent(
            action = MainActivity.ACTION_SHOW_DAILY_FORECAST,
            extras = mapOf(
                MainActivity.KEY_MAIN_ACTIVITY_LOCATION_FORMATTED_ID to "sanford",
                MainActivity.KEY_DAILY_INDEX to 2
            )
        )

        invokeConsumeIntentAction(intent)
        invokeConsumeIntentAction(intent)

        verify(exactly = 1) { IntentHelper.startDailyWeatherActivity(activity, "sanford", 2) }
        intent.action shouldBe null
        intent.getIntExtra(MainActivity.KEY_DAILY_INDEX, -1) shouldBe -1
    }

    @Test
    fun `consumeIntentAction with ACTION_MANAGEMENT clears action and does not reopen management on second call`() {
        val intent = fakeIntent(action = MainActivity.ACTION_MANAGEMENT)

        invokeConsumeIntentAction(intent)
        invokeConsumeIntentAction(intent)

        verify(exactly = 1) { activity.setManagementFragmentVisibility(true) }
        intent.action shouldBe null
    }

    @Test
    fun `consumeIntentAction with geo ACTION_VIEW clears action and data and does not prompt twice`() {
        val geoUri = mockk<Uri>().apply {
            every { scheme } returns "geo"
            every { schemeSpecificPart } returns "28.8029,-81.2695"
        }
        val intent = fakeIntent(action = MainActivity.ACTION_VIEW, data = geoUri)

        invokeConsumeIntentAction(intent)
        invokeConsumeIntentAction(intent)

        verify(exactly = 1) {
            viewModel.askToAddLocation(
                context = activity,
                latitude = 28.8029,
                longitude = -81.2695
            )
        }
        intent.action shouldBe null
        intent.data shouldBe null
    }

    @Test
    fun `onNewIntent updates activity intent and consumes new intent instead of stale getIntent`() {
        val staleAlertIntent = fakeIntent(
            action = MainActivity.ACTION_SHOW_ALERTS,
            extras = mapOf(
                MainActivity.KEY_MAIN_ACTIVITY_LOCATION_FORMATTED_ID to "san_diego",
                MainActivity.KEY_MAIN_ACTIVITY_ALERT_ID to "alert_old"
            )
        )
        val newDailyIntent = fakeIntent(
            action = MainActivity.ACTION_SHOW_DAILY_FORECAST,
            extras = mapOf(
                MainActivity.KEY_MAIN_ACTIVITY_LOCATION_FORMATTED_ID to "london",
                MainActivity.KEY_DAILY_INDEX to 3
            )
        )

        var currentActivityIntent: Intent = staleAlertIntent
        every { activity.intent } answers { currentActivityIntent }
        every { activity.setIntent(any()) } answers { currentActivityIntent = firstArg() }

        invokeOnNewIntent(newDailyIntent)

        verify(exactly = 1) { activity.setIntent(newDailyIntent) }
        verify(exactly = 1) { IntentHelper.startDailyWeatherActivity(activity, "london", 3) }
        verify(exactly = 0) { IntentHelper.startAlertActivity(any(), any(), any()) }
        verify(exactly = 0) { IntentHelper.startAlertActivity(any(), any()) }
        newDailyIntent.action shouldBe null
    }

    @Test
    fun `consumeIntentAction ignores intent launched from recents history`() {
        val intent = fakeIntent(
            action = MainActivity.ACTION_SHOW_ALERTS,
            extras = mapOf(
                MainActivity.KEY_MAIN_ACTIVITY_LOCATION_FORMATTED_ID to "san_diego",
                MainActivity.KEY_MAIN_ACTIVITY_ALERT_ID to "alert_123"
            ),
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY
        )

        invokeConsumeIntentAction(intent)

        verify(exactly = 0) { IntentHelper.startAlertActivity(any(), any(), any()) }
        verify(exactly = 0) { IntentHelper.startAlertActivity(any(), any()) }
    }
}
