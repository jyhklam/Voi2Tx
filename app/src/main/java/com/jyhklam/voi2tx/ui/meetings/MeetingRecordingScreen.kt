package com.jyhklam.voi2tx.ui.meetings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jyhklam.voi2tx.R
import com.jyhklam.voi2tx.domain.MeetingMark
import com.jyhklam.voi2tx.domain.MeetingType
import com.jyhklam.voi2tx.recording.RecordingState
import com.jyhklam.voi2tx.ui.common.formatTimer
import com.jyhklam.voi2tx.ui.theme.Voi2TxColors
import kotlinx.coroutines.delay

/** Recording a meeting: the timer, Bookmark and Photo while it runs, Pause/Resume and Stop & save. */
@Composable
fun MeetingRecordingScreen(
    state: RecordingState.Active,
    title: String,
    type: MeetingType,
    marks: List<MeetingMark>,
    onBookmark: () -> Unit,
    onPhoto: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit,
    showMovingPictureTip: Boolean,
    onTipSeen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(state) {
        while (true) {
            now = android.os.SystemClock.elapsedRealtime()
            delay(250)
        }
    }
    Column(modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(typeLabel(type), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (showMovingPictureTip) {
            Spacer(Modifier.height(16.dp))
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Voi2TxColors.WarnSoft).padding(start = 16.dp, end = 8.dp, top = 12.dp),
            ) {
                Text(stringResource(R.string.moving_picture_tip), color = Voi2TxColors.Warn, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = onTipSeen, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.got_it)) }
            }
        }
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(if (state.paused) Voi2TxColors.Muted else Voi2TxColors.RecordRed))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(if (state.paused) R.string.paused else R.string.recording),
                color = if (state.paused) MaterialTheme.colorScheme.onSurfaceVariant else Voi2TxColors.Warn,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(formatTimer(state.elapsedMillis(now)), fontSize = 64.sp, fontWeight = FontWeight.SemiBold)
        if (marks.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                pluralStringResource(R.plurals.marks_so_far, marks.size, marks.size) + " · " + formatStamp(marks.maxOf { it.atMillis }),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.weight(1f))
        Row(
            Modifier.fillMaxWidth().padding(bottom = 16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Round(R.drawable.ic_bookmark, stringResource(R.string.bookmark), 64, onClick = onBookmark)
            Round(R.drawable.ic_camera, stringResource(R.string.photo), 64, onClick = onPhoto)
        }
        Row(
            Modifier.fillMaxWidth().padding(bottom = 24.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.paused) {
                Round(R.drawable.ic_mic, stringResource(R.string.resume), 56, onClick = onResume)
            } else {
                Round(R.drawable.ic_pause, stringResource(R.string.pause), 56, onClick = onPause)
            }
            Round(R.drawable.ic_stop, stringResource(R.string.stop_and_save), 88, primary = true, onClick = onStop)
        }
    }
}

@Composable
private fun Round(icon: Int, label: String, size: Int, primary: Boolean = false, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        FilledIconButton(
            onClick = onClick,
            modifier = Modifier.size(size.dp),
            colors = if (primary) {
                IconButtonDefaults.filledIconButtonColors()
            } else {
                IconButtonDefaults.filledIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                )
            },
        ) {
            Icon(painterResource(icon), contentDescription = label, modifier = Modifier.size(if (primary) 34.dp else 24.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = if (primary) FontWeight.Bold else FontWeight.Normal)
    }
}
