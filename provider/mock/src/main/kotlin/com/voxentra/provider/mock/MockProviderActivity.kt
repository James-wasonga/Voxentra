package com.voxentra.provider.mock

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Science
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Simulated payment interface ("Voxentra Simulator"). Deliberately NOT styled like any real
 * provider, prominently labelled, and never asks for a PIN. No money moves.
 */
class MockProviderActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val dark = isSystemInDarkTheme()
            MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = Amber, secondary = Amber) else lightColorScheme(primary = AmberDark, secondary = AmberDark)) {
                MockProviderScreen(MockProviderEngine.shared, onExit = { finish() })
            }
        }
    }

    companion object {
        fun intent(context: Context): Intent =
            Intent(context, MockProviderActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}

private val Amber = Color(0xFFFFB300)
private val AmberDark = Color(0xFF8A5A00)

@Composable
fun MockProviderScreen(engine: MockProviderEngine, onExit: () -> Unit) {
    val s by engine.state.collectAsStateWithLifecycle()
    BackHandler {
        if (s.screen == MockScreen.HOME) onExit() else engine.navigate(MockScreen.HOME)
    }
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        SimulatorBanner()
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (s.screen) {
                MockScreen.HOME -> Home(engine)
                MockScreen.LIPA_MENU -> LipaMenu(engine)
                MockScreen.BALANCE -> Info(stringResource(R.string.mock_balance_title), stringResource(R.string.mock_balance_body), engine)
                MockScreen.SEND_MONEY, MockScreen.BUY_GOODS, MockScreen.PAYBILL, MockScreen.AIRTIME -> Form(s, engine)
                MockScreen.CONFIRM -> Confirm(s, engine)
                MockScreen.AUTHORIZATION -> Authorization(engine)
                MockScreen.RESULT -> Result(s, engine)
            }
        }
    }
}

@Composable
private fun SimulatorBanner() {
    Row(
        Modifier.fillMaxWidth().background(Amber).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.Science, contentDescription = null, tint = Color.Black)
        Text(stringResource(R.string.mock_banner), color = Color.Black, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Title(text: String) =
    Text(text, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })

@Composable
private fun MenuButton(text: String, onClick: () -> Unit) =
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text(text) }

@Composable
private fun Home(e: MockProviderEngine) {
    Title(stringResource(R.string.mock_home_title))
    MenuButton(stringResource(R.string.mock_send_money)) { e.navigate(MockScreen.SEND_MONEY) }
    MenuButton(stringResource(R.string.mock_lipa)) { e.navigate(MockScreen.LIPA_MENU) }
    MenuButton(stringResource(R.string.mock_airtime)) { e.navigate(MockScreen.AIRTIME) }
    MenuButton(stringResource(R.string.mock_balance)) { e.navigate(MockScreen.BALANCE) }
}

@Composable
private fun LipaMenu(e: MockProviderEngine) {
    Title(stringResource(R.string.mock_lipa))
    MenuButton(stringResource(R.string.mock_buy_goods)) { e.navigate(MockScreen.BUY_GOODS) }
    MenuButton(stringResource(R.string.mock_paybill)) { e.navigate(MockScreen.PAYBILL) }
    MenuButton(stringResource(R.string.mock_back)) { e.navigate(MockScreen.HOME) }
}

@Composable
private fun Info(title: String, body: String, e: MockProviderEngine) {
    Title(title)
    Text(body)
    MenuButton(stringResource(R.string.mock_back)) { e.navigate(MockScreen.HOME) }
}

@Composable
private fun fieldLabel(f: MockField) = stringResource(
    when (f) {
        MockField.PHONE -> R.string.mock_field_phone
        MockField.AMOUNT -> R.string.mock_field_amount
        MockField.TILL -> R.string.mock_field_till
        MockField.BUSINESS -> R.string.mock_field_business
        MockField.ACCOUNT -> R.string.mock_field_account
    },
)

@Composable
private fun screenTitle(screen: MockScreen) = stringResource(
    when (screen) {
        MockScreen.SEND_MONEY -> R.string.mock_send_money
        MockScreen.BUY_GOODS -> R.string.mock_buy_goods
        MockScreen.PAYBILL -> R.string.mock_paybill
        MockScreen.AIRTIME -> R.string.mock_airtime
        else -> R.string.mock_home_title
    },
)

@Composable
private fun Form(s: MockProviderState, e: MockProviderEngine) {
    Title(screenTitle(s.screen))
    val order = listOf(MockField.PHONE, MockField.TILL, MockField.BUSINESS, MockField.ACCOUNT, MockField.AMOUNT)
    order.filter { it in e.requiredFields(s.screen) }.forEach { f ->
        OutlinedTextField(
            value = s.fields[f].orEmpty(),
            onValueChange = { v -> e.setField(f, v) },
            label = { Text(fieldLabel(f)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = if (f == MockField.ACCOUNT) KeyboardType.Text else KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
    }
    Button(onClick = { e.userSubmitForm() }, enabled = e.isFormComplete(), modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text(stringResource(R.string.mock_continue))
    }
    MenuButton(stringResource(R.string.mock_back)) { e.navigate(MockScreen.HOME) }
}

@Composable
private fun Confirm(s: MockProviderState, e: MockProviderEngine) {
    Title(stringResource(R.string.mock_confirm_title))
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(screenTitle(s.formScreen ?: MockScreen.HOME), fontWeight = FontWeight.Bold)
            s.fields.forEach { (k, v) -> Text("${fieldLabel(k)}: ${if (v == MockProviderAdapter.OWN_NUMBER) stringResource(R.string.mock_own_number) else v}") }
        }
    }
    Text(stringResource(R.string.mock_confirm_note), style = MaterialTheme.typography.bodySmall)
    Button(onClick = { e.userProceedToAuthorization() }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text(stringResource(R.string.mock_proceed))
    }
    MenuButton(stringResource(R.string.mock_cancel)) { e.navigate(MockScreen.HOME) }
}

@Composable
private fun Authorization(e: MockProviderEngine) {
    Title(stringResource(R.string.mock_auth_title))
    Text(stringResource(R.string.mock_auth_body))
    Button(onClick = { e.userAuthorize() }, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
        Text(stringResource(R.string.mock_auth_approve))
    }
    MenuButton(stringResource(R.string.mock_auth_decline)) { e.userDecline() }
}

@Composable
private fun Result(s: MockProviderState, e: MockProviderEngine) {
    Title(stringResource(R.string.mock_result_title))
    if (s.outcome == MockOutcome.APPROVED_SIMULATED) {
        Text(stringResource(R.string.mock_result_ok, s.reference.orEmpty()))
    } else {
        Text(stringResource(R.string.mock_result_declined))
    }
    MenuButton(stringResource(R.string.mock_done)) { e.clear() }
}
