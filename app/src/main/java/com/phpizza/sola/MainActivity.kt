package com.phpizza.sola

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.phpizza.sola.ui.login.LoginScreen
import com.phpizza.sola.ui.login.LoginScreenPreviewContent
import com.phpizza.sola.ui.theme.SolaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            com.phpizza.sola.ui.theme.AppAppearance {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    LoginScreen()
                }
            }
        }
    }
}

@Preview(showBackground = true, name = "Login Screen")
@Composable
fun MainActivityPreview() {
    SolaTheme {
        LoginScreenPreviewContent()
    }
}
