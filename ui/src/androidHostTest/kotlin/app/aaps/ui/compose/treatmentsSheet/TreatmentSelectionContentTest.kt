package app.aaps.ui.compose.treatmentsSheet

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.aaps.core.interfaces.navigation.ElementType
import app.aaps.core.keys.interfaces.ClientRole
import app.aaps.core.ui.compose.LocalClientRole
import app.aaps.core.ui.compose.LocalConfig
import app.aaps.core.ui.compose.navigation.NavigationRequest
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.aaps.core.interfaces.configuration.Config as AppConfig
import app.aaps.core.interfaces.R as InterfacesR
import app.aaps.core.ui.R as CoreUiR

/** Robolectric composable test for [TreatmentSelectionContent]: header renders (all action buttons enabled) + settings fires. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class TreatmentSelectionContentTest {

    @get:Rule
    val compose = createComposeRule()

    private val config: AppConfig = mock()

    private lateinit var treatmentsLabel: String
    private lateinit var settingsLabel: String
    private lateinit var insulinLabel: String
    private lateinit var carbsLabel: String
    private lateinit var planLabel: String
    private lateinit var calculatorLabel: String

    @Before
    fun setUp() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        treatmentsLabel = ctx.getString(CoreUiR.string.treatments)
        settingsLabel = ctx.getString(CoreUiR.string.settings)
        insulinLabel = ctx.getString(CoreUiR.string.overview_insulin_label)
        carbsLabel = ctx.getString(InterfacesR.string.carbs)
        planLabel = ctx.getString(CoreUiR.string.plan_your_day)
        calculatorLabel = ctx.getString(CoreUiR.string.boluswizard)
    }

    @Test
    fun rendersHeaderAndFiresSettings() {
        var settingsClicked = false
        compose.setContent {
            CompositionLocalProvider(LocalConfig provides config) {
                MaterialTheme {
                TreatmentSelectionContent(
                    onDismiss = {},
                    onNavigate = {},
                    quickWizardItems = emptyList(),
                    showCgm = true,
                    showCalibration = true,
                    showTreatment = true,
                    showInsulin = true,
                    showCarbs = true,
                    showPlanDay = true,
                    showCalculator = true,
                    isDexcomSource = false,
                    showSettingsIcon = true,
                    onSettingsClick = { settingsClicked = true }
                )
                }
            }
        }
        compose.onNodeWithText(treatmentsLabel).assertIsDisplayed()
        compose.onNodeWithContentDescription(settingsLabel).performClick()
        assertThat(settingsClicked).isTrue()
    }

    @Test
    fun planYourDayIsAfterInsulinAndCarbsAndBeforeCalculator() {
        var destination: NavigationRequest? = null
        renderPlanMenu(ClientRole.MealAssistant) { destination = it }
        val insulinTop = compose.onNodeWithText(insulinLabel).fetchSemanticsNode().boundsInRoot.top
        val carbsTop = compose.onNodeWithText(carbsLabel).fetchSemanticsNode().boundsInRoot.top
        val planTop = compose.onNodeWithText(planLabel).fetchSemanticsNode().boundsInRoot.top
        val calculatorTop = compose.onNodeWithText(calculatorLabel).fetchSemanticsNode().boundsInRoot.top
        assertThat(insulinTop).isLessThan(carbsTop)
        assertThat(carbsTop).isLessThan(planTop)
        assertThat(planTop).isLessThan(calculatorTop)
        compose.onNodeWithText(planLabel).performClick()
        assertThat(destination).isEqualTo(NavigationRequest.Element(ElementType.PLAN_DAY))
    }

    @Test
    fun readOnlyClientDoesNotSeePlanYourDayOrInsulin() {
        renderPlanMenu(ClientRole.ReadOnly) {}
        compose.onNodeWithText(insulinLabel).assertDoesNotExist()
        compose.onNodeWithText(planLabel).assertDoesNotExist()
    }

    private fun renderPlanMenu(role: ClientRole, onNavigate: (NavigationRequest) -> Unit) {
        whenever(config.AAPSCLIENT).thenReturn(true)
        compose.setContent {
            CompositionLocalProvider(LocalConfig provides config, LocalClientRole provides role) {
                MaterialTheme {
                    TreatmentSelectionContent(
                        onDismiss = {},
                        onNavigate = onNavigate,
                        quickWizardItems = emptyList(),
                        showCgm = false,
                        showCalibration = false,
                        showTreatment = false,
                        showInsulin = true,
                        showCarbs = true,
                        showPlanDay = true,
                        showCalculator = true,
                        isDexcomSource = false,
                        showSettingsIcon = false,
                        onSettingsClick = {}
                    )
                }
            }
        }
    }
}
