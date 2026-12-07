package edu.sswu.harudam

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import edu.sswu.harudam.model.TravelPlace
import edu.sswu.harudam.ui.components.TripGoogleMap
import org.junit.Rule
import org.junit.Test

class MapSmallViewportTest {
    @get:Rule val compose = createComposeRule()

    @Test fun shortMapWithMultiplePinsSurvivesResizeAndTyping() {
        compose.setContent {
            var tall by remember { mutableStateOf(false) }
            var text by remember { mutableStateOf("") }
            MaterialTheme {
                Column {
                    TripGoogleMap(
                        places = listOf(
                            TravelPlace("a", "서울", "", "OTHER", "", 37.59, 127.01, null, null, "", null),
                            TravelPlace("b", "부산", "", "OTHER", "", 35.16, 129.16, null, null, "", null)),
                        modifier = Modifier.fillMaxWidth().height(if (tall) 220.dp else 90.dp))
                    androidx.compose.material3.Button(onClick = { tall = !tall }) { androidx.compose.material3.Text("크기 변경") }
                    androidx.compose.material3.OutlinedTextField(value = text, onValueChange = { text = it }, label = { androidx.compose.material3.Text("입력 확인") })
                }
            }
        }
        repeat(4) {
            compose.onNodeWithText("크기 변경").performClick()
            compose.waitForIdle()
        }
        compose.onNodeWithText("입력 확인").performTextInput("반응 확인")
        compose.onNodeWithText("반응 확인").assertExists()
    }
}
