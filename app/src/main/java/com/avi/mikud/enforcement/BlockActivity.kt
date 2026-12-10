package com.avi.mikud.enforcement

import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.avi.mikud.MainActivity
import com.avi.mikud.R
import com.avi.mikud.data.db.EventDao
import com.avi.mikud.data.prefs.StateStore
import com.avi.mikud.data.system.AppsRepository
import com.avi.mikud.domain.engine.BlockReason
import com.avi.mikud.domain.engine.Decision
import com.avi.mikud.domain.engine.NextAction
import com.avi.mikud.domain.model.AppSettings
import com.avi.mikud.ui.components.formatDuration
import com.avi.mikud.ui.components.formatTime
import com.avi.mikud.ui.components.reasonText
import com.avi.mikud.ui.theme.MikudTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import com.avi.mikud.domain.engine.DecisionType
import androidx.lifecycle.repeatOnLifecycle

/** Full-screen block screen shown on top of a blocked app. */
@AndroidEntryPoint
class BlockActivity : ComponentActivity() {

    @Inject lateinit var apps: AppsRepository
    @Inject lateinit var events: EventDao
    @Inject lateinit var store: StateStore
    @Inject lateinit var rules: com.avi.mikud.data.repo.RuleStore
    @Inject lateinit var parentControl: ParentControl

    private var data by mutableStateOf<BlockData?>(null)
    private var attempts by mutableIntStateOf(0)
    private var settings by mutableStateOf(AppSettings())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goHome()
        })
        load(intent)
        // The block can end while this screen is open (the parent unlocked, time ran out, the lock ended):
        // then step aside on its own instead of staying until the user closes it.
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                while (true) {
                    delay(1_500)
                    if (stillBlocked() == false) {
                        android.widget.Toast.makeText(this@BlockActivity, getString(R.string.block_ended), android.widget.Toast.LENGTH_SHORT).show()
                        finish()
                        break
                    }
                }
            }
        }
        setContent {
            MikudTheme(theme = settings.theme, dynamic = settings.dynamicColor) {
                data?.let { BlockScreen(it, attempts, settings, onClose = ::goHome, onManage = ::openApp) }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        load(intent)
    }

    private fun load(i: Intent) {
        val pkg = i.getStringExtra(EXTRA_PKG) ?: run { finish(); return }
        val d = BlockData(
            pkg = pkg,
            label = apps.label(pkg),
            kind = i.getStringExtra(EXTRA_KIND) ?: BlockAccessibilityService.KIND_APP,
            reason = runCatching { BlockReason.valueOf(i.getStringExtra(EXTRA_REASON)!!) }.getOrDefault(BlockReason.NONE),
            profileName = i.getStringExtra(EXTRA_PROFILE),
            until = i.getLongExtra(EXTRA_UNTIL, 0L).takeIf { it > 0 },
            next = runCatching { NextAction.valueOf(i.getStringExtra(EXTRA_NEXT)!!) }.getOrDefault(NextAction.NONE),
            others = i.getIntExtra(EXTRA_COUNT, 1) - 1,
        )
        data = d
        lifecycleScope.launch {
            settings = store.settings.first()
            val dayStart = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            attempts = events.attemptsSince(pkg, dayStart)
        }
    }

    /** Is the app behind this screen still blocked? null = can't tell (website / in-app content: those are re-checked when seen). */
    private fun stillBlocked(): Boolean? {
        val d = data ?: return null
        if (d.kind != BlockAccessibilityService.KIND_APP) return null
        val snap = rules.snapshot.value
        if (!snap.loaded) return null
        val st = rules.engineState(snap = snap)
        var dec = rules.engine.evaluateApp(d.pkg, st)
        if (dec.type == DecisionType.ALLOW) dec = rules.engine.evaluateUnsupportedBrowser(d.pkg, st)
        return dec.type == DecisionType.BLOCK || dec.type == DecisionType.ENFORCEMENT_UNAVAILABLE
    }

    private fun goHome() {
        startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }

    private fun askParent() {
        startActivity(Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_TRUST)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }

    private fun openApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }

    data class BlockData(
        val pkg: String, val label: String, val kind: String, val reason: BlockReason, val profileName: String?,
        val until: Long?, val next: NextAction, val others: Int,
    )

    // A child's phone: while this screen shows, ask the parent's server every few seconds, so "open" lands at once.
    override fun onStart() { super.onStart(); if (rules.childMode()) { parentControl.fast(true); fastOn = true } }
    override fun onStop() { if (fastOn) { parentControl.fast(false); fastOn = false }; super.onStop() }
    private var fastOn = false

    override fun onResume() { super.onResume(); visible = true }
    override fun onPause() { super.onPause(); visible = false }

    companion object {
        /** True while the block screen is in front; lets the service skip duplicate launches safely. */
        @Volatile var visible = false

        private const val EXTRA_PKG = "pkg"
        private const val EXTRA_KIND = "kind"
        private const val EXTRA_REASON = "reason"
        private const val EXTRA_PROFILE = "profile"
        private const val EXTRA_UNTIL = "until"
        private const val EXTRA_NEXT = "next"
        private const val EXTRA_COUNT = "count"

        fun show(context: Context, pkg: String, d: Decision, kind: String) {
            val i = Intent(context, BlockActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra(EXTRA_PKG, pkg)
                .putExtra(EXTRA_KIND, kind)
                .putExtra(EXTRA_REASON, d.reason.name)
                .putExtra(EXTRA_PROFILE, d.profileName)
                .putExtra(EXTRA_UNTIL, d.until ?: 0L)
                .putExtra(EXTRA_NEXT, d.nextAction.name)
                .putExtra(EXTRA_COUNT, d.matches.size)
            context.startActivity(i)
        }
    }

    @Composable
    private fun BlockScreen(d: BlockData, attempts: Int, s: AppSettings, onClose: () -> Unit, onManage: () -> Unit) {
        val style = s.blockScreen
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        var closeEnabledIn by remember(d) { mutableIntStateOf(style.backButtonDelaySec) }
        LaunchedEffect(d) {
            while (true) {
                delay(1000)
                now = System.currentTimeMillis()
                if (closeEnabledIn > 0) closeEnabledIn--
                if (d.until != null && now >= d.until) { onClose(); break }
            }
        }
        val bg = if (style.backgroundColor != 0L) Color(style.backgroundColor) else MaterialTheme.colorScheme.background
        Surface(Modifier.fillMaxSize(), color = bg) {
            Column(
                Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Spacer(Modifier.height(24.dp))
                val icon = remember(d.pkg) { apps.icon(d.pkg, 160) }
                // Focus ring (design kit): app icon inside a jade ring.
                val ring = MaterialTheme.colorScheme.primary
                val track = MaterialTheme.colorScheme.surfaceContainerHigh
                Box(Modifier.size(132.dp).drawBehind {
                    val w = 6.dp.toPx()
                    drawCircle(track, radius = size.minDimension / 2 - w / 2, style = Stroke(w))
                    drawArc(ring, -90f, 270f, false, topLeft = Offset(w / 2, w / 2),
                        size = Size(size.width - w, size.height - w), style = Stroke(w, cap = StrokeCap.Round))
                }, contentAlignment = Alignment.Center) {
                    if (icon != null) Image(icon.asImageBitmap(), null, Modifier.size(72.dp).clip(CircleShape))
                    else Box(Modifier.size(28.dp).clip(CircleShape).background(ring))
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    style.title.ifBlank { stringResource(R.string.block_title, d.label) },
                    style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(8.dp))
                Text(reasonText(d.reason, d.profileName), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (d.reason == BlockReason.SELF_LOCK) Text(stringResource(R.string.self_lock_how_to_end), style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (d.others > 0) Text(stringResource(R.string.block_more_rules, d.others), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(20.dp))
                if (d.until != null) {
                    Text(formatDuration(d.until - now, seconds = true), style = MaterialTheme.typography.displaySmall)
                    Text(stringResource(R.string.block_until, formatTime(d.until)), style = MaterialTheme.typography.bodyMedium)
                } else {
                    Text(stringResource(R.string.block_no_end), style = MaterialTheme.typography.titleMedium)
                }
                if (attempts > 0) {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.block_attempts_today, attempts), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (style.message.isNotBlank()) {
                    Spacer(Modifier.height(20.dp))
                    Text(style.message, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                } else if (style.showQuote) {
                    val quotes = stringArrayResource(R.array.quotes)
                    val q = remember(d) { quotes.random() }
                    Spacer(Modifier.height(20.dp))
                    Text("“$q”", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp))
                }
                if (style.showBreathing) {
                    Spacer(Modifier.height(28.dp))
                    Breathing()
                }
                Spacer(Modifier.height(28.dp))
                Button(onClick = onClose, enabled = closeEnabledIn <= 0, modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp)) {
                    Text(if (closeEnabledIn > 0) stringResource(R.string.block_close_in, closeEnabledIn) else stringResource(R.string.block_close))
                }
                if (d.next == NextAction.ASK_PARENT) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = ::askParent, modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp)) {
                        Text(stringResource(R.string.block_ask_parent))
                    }
                }
                if (d.next == NextAction.STOP_OR_PAUSE || d.next == NextAction.REQUEST_UNLOCK) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = onManage, modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp)) {
                        Text(stringResource(if (d.next == NextAction.REQUEST_UNLOCK) R.string.block_request_unlock else R.string.block_manage))
                    }
                }
                TextButton(onClick = onClose) { Text(stringResource(R.string.block_go_home)) }
            }
        }
    }

    @Composable
    private fun Breathing() {
        val t = rememberInfiniteTransition(label = "breath")
        val scale by t.animateFloat(0.6f, 1f, infiniteRepeatable(tween(4000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "s")
        Box(contentAlignment = Alignment.Center) {
            Box(Modifier.size(120.dp).scale(scale).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer))
            Text(stringResource(R.string.breathe_hint), color = MaterialTheme.colorScheme.onPrimaryContainer, style = MaterialTheme.typography.labelSmall)
        }
    }
}
