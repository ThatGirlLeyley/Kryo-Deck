package to.kryo.kryodeck

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

private val MUTED = Color(0xFF8C8C8C)

/** Games tab: the library of games on this phone, in the Games folder. */
@Composable
fun GamesScreen(ctx: Context) {
    val scope = rememberCoroutineScope()
    val folder = remember { Games.folder(ctx) }
    var games by remember { mutableStateOf<List<DeviceGame>?>(null) }

    fun refresh() {
        scope.launch { games = Games.scan(ctx) }
    }

    // Scan on first open, and again when the tab comes back.
    LaunchedEffect(Unit) { refresh() }

    Column(
        Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Games", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Games on this phone",
                    fontSize = 14.sp,
                    color = MUTED,
                )
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { games = null; refresh() }, enabled = games != null) {
                Text("Refresh")
            }
        }

        Text(
            "Games folder: ${folder.path}",
            fontSize = 12.sp,
            color = MUTED,
            modifier = Modifier.padding(top = 8.dp, bottom = 4.dp),
        )
        Text(
            "Put each game in its own folder inside the Games folder, then tap Refresh.",
            fontSize = 13.sp,
            color = MUTED,
            modifier = Modifier.padding(bottom = 10.dp),
        )

        val list = games
        if (list == null) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 24.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.width(22.dp).height(22.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Scanning the Games folder...", color = MUTED)
            }
        } else if (list.isEmpty()) {
            Text(
                "No games yet. The Games folder is empty.",
                fontSize = 15.sp,
                color = MUTED,
                modifier = Modifier.padding(vertical = 20.dp),
            )
        } else {
            Text(
                "${list.size} game${if (list.size == 1) "" else "s"}  ·  ${formatBytes(list.sumOf { it.sizeBytes })} total",
                fontSize = 13.sp,
                color = MUTED,
                modifier = Modifier.padding(bottom = 4.dp),
            )
            list.forEach { g ->
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            g.title,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(formatBytes(g.sizeBytes), fontSize = 14.sp, color = MUTED)
                    }
                    Text(
                        "${g.kind.label}  ·  Can play with: ${g.kind.canPlay}",
                        fontSize = 13.sp,
                        color = MUTED,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    // Turnip is the open Vulkan driver for Adreno GPUs. The choice is
                    // saved per game now and will be handed to the player later.
                    Row(
                        Modifier.fillMaxWidth().padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = g.turnip,
                            onCheckedChange = { on ->
                                Games.setTurnip(ctx, g.key, on)
                                games = list.map { if (it.key == g.key) it.copy(turnip = on) else it }
                            },
                        )
                        Text("Use Turnip driver", fontSize = 14.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        HorizontalDivider()
        Text(
            "Players are not wired up yet. Kryoto Desktop is the default way to play. " +
                "GameNative (maybe an Android recomp launcher) will be an optional add-on download.",
            fontSize = 13.sp,
            color = MUTED,
            modifier = Modifier.padding(top = 10.dp, bottom = 8.dp),
        )
    }
}
