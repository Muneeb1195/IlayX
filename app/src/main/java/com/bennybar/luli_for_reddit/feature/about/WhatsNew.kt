package com.bennybar.luli_for_reddit.feature.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bennybar.luli_for_reddit.app
import com.bennybar.luli_for_reddit.core.XConstants
import com.bennybar.luli_for_reddit.feature.feed.MenuGroup
import com.bennybar.luli_for_reddit.ui.Overlays
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
fun showWhatsNewSheet() {
    app.scope.launch {
        Overlays.show<Unit> { done ->
            ModalBottomSheet(onDismissRequest = { done(null) }) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "What's new in v${XConstants.APP_VERSION}",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                    MenuGroup {
                        item("All 7 card layouts restored", subtitle = "Classic, Cards, Mini cards (+ thumb left), Calm, Calm cards, Compact & Compact cards")
                        item("Focal tweet metrics fix", subtitle = "Reposts, Quotes, Likes, Bookmarks & Views now wrap cleanly on narrow screens")
                        item("Expressive bottom-sheet menus", subtitle = "Rounded pill groups for post actions and Home quick menu")
                        item("Full reply thread controls", subtitle = "Customizable reply swipes, Calm/Cards reply style, avatars, volume-key jump & Share as image")
                        item("Browse Media & parallax profile banner", subtitle = "Vertical swipeable media browser with All / Images / Videos filters")
                        item("Settings search & customization", subtitle = "Search bar, App Icon picker, Save media folder, Sidebar & Explore order sheets")
                        item("In-app updater, Reminders & Keyboard paste", subtitle = "Direct APK updates, post reminders, and Gboard GIF/image paste in Composer")
                    }
                }
            }
        }
    }
}
