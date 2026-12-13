package dev.huidou.dbtool

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.huidou.dbtool.ui.DatabaseManagementScreen
import dev.huidou.dbtool.ui.theme.DtoolTheme
import dev.huidou.dbtool.ui.theme.ThemeMode
import dev.huidou.dbtool.ui.theme.ThemeViewModel
import dev.huidou.dbtool.ui.theme.isDarkTheme

/**
 * 应用入口 Activity：装配主题（跟随系统 / 浅色 / 深色 / 动态取色）并承载主界面。
 */
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val themeViewModel: ThemeViewModel = viewModel()
            val darkTheme by themeViewModel.themeMode.collectAsState(initial = ThemeMode.SYSTEM)
            val isDark = when (darkTheme) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> themeViewModel.isDarkTheme()
            }
            val useDynamicColor by themeViewModel.dynamicColor.collectAsState(initial = true)
            DtoolTheme(darkTheme = isDark, dynamicColor = useDynamicColor) {
                DatabaseManagementScreen(
                    themeViewModel = themeViewModel
                )
            }
        }
    }
}