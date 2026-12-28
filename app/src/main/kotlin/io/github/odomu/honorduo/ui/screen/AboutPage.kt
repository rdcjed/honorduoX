/*
 * Copyright (C) 2026 odomu and HonorDuo contributors
 * SPDX-License-Identifier: Apache-2.0
 */

package io.github.odomu.honorduo.ui.screen

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.odomu.honorduo.BuildConfig
import io.github.odomu.honorduo.R
import io.github.odomu.honorduo.ui.component.AmbientMeshBackground
import io.github.odomu.honorduo.ui.manager.AppUpdater
import io.github.odomu.honorduo.ui.manager.UpdateState
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.shader.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** App information and update actions over the animated background. */
@Composable
internal fun AboutPage(
    updater: AppUpdater,
    onBack: () -> Unit,
    onCheckUpdate: () -> Unit,
    onShowReleaseNotes: () -> Unit,
    releaseDialog: @Composable () -> Unit,
) {
    val scrollBehavior = MiuixScrollBehavior(rememberTopAppBarState())
    val listState = rememberLazyListState()
    val repoUrl = "https://github.com/${BuildConfig.REPO_SLUG}"
    val originalRepoUrl = "https://github.com/yixing233/HyperDuo"
    val hasRepo = BuildConfig.REPO_SLUG.isNotBlank()
    val isDark = isSystemInDarkTheme()
    val navPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val state = updater.state
    val updateSummary: String = when (state) {
        is UpdateState.Idle -> "检查是否有可用新版本"
        is UpdateState.Checking -> "正在检查更新…"
        is UpdateState.UpToDate -> "已是最新版本 ${state.current}"
        is UpdateState.NoRelease -> "当前为最新发布版本"
        is UpdateState.Available -> "发现新版本 ${state.info.version}，点击查看"
        is UpdateState.Downloading -> "正在下载 ${(state.progress * 100).toInt()}%"
        is UpdateState.Ready -> "新版本已下载完成，点击安装"
        is UpdateState.Failed -> state.detail?.takeIf { it.isNotBlank() } ?: "检查更新失败"
    }

    val shaderSupported = remember { isRuntimeShaderSupported() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clickable(interactionSource = null, indication = null, onClick = {}),
    ) {
        if (shaderSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            AmbientMeshBackground(
                isDark = isDark,
            )
        } else {
            val fallbackBrush = if (isDark) {
                Brush.verticalGradient(listOf(Color(0xFF161F2E), Color(0xFF1E172E), Color(0xFF121824)))
            } else {
                Brush.verticalGradient(listOf(Color(0xFFEBF1FA), Color(0xFFF6ECF8), Color(0xFFEAF1F8)))
            }
            Box(modifier = Modifier.fillMaxSize().background(fallbackBrush))
        }

        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                SmallTopAppBar(
                    title = stringResource(R.string.about_title),
                    scrollBehavior = scrollBehavior,
                    color = Color.Transparent,
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                        ) {
                            Icon(
                                imageVector = ImageVector.vectorResource(R.drawable.ic_arrow_back),
                                contentDescription = stringResource(R.string.back),
                                tint = MiuixTheme.colorScheme.onSurface,
                            )
                        }
                    },
                )
            },
        ) { innerPadding ->
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = innerPadding.calculateTopPadding(),
                    bottom = navPadding + 12.dp,
                ),
            ) {
                item(key = "aboutBrand") { AboutBrandHeader() }

                // Consolidated actions and settings card
                item(key = "aboutActionGroup") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.defaultColors(
                            color = if (isDark) Color(0xFF24242A) else Color.White,
                        ),
                    ) {
                        AboutAction(
                            title = stringResource(R.string.update_title),
                            summary = updateSummary,
                            busy = state is UpdateState.Checking || state is UpdateState.Downloading,
                            onClick = onCheckUpdate,
                        )
                        AboutAction(
                            title = stringResource(R.string.release_notes_title),
                            summary = stringResource(R.string.release_notes_summary),
                            onClick = onShowReleaseNotes,
                        )
                        if (hasRepo) {
                            AboutAction(
                                title = stringResource(R.string.view_repository_title),
                                summary = stringResource(R.string.view_repository_summary),
                                onClick = { updater.openInBrowser(repoUrl) },
                            )
                        }
                        AboutAction(
                            title = stringResource(R.string.view_original_repo_title),
                            summary = stringResource(R.string.view_original_repo_summary),
                            onClick = { updater.openInBrowser(originalRepoUrl) },
                        )
                    }
                }

            }
            releaseDialog()
        }
    }
}

@Composable
private fun AboutBrandHeader() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val context = LocalContext.current
        val appIcon = remember(context, LocalConfiguration.current) {
            context.applicationInfo.loadIcon(context.packageManager)
        }
        Canvas(modifier = Modifier.size(56.dp)) {
            appIcon.setBounds(0, 0, size.width.toInt(), size.height.toInt())
            appIcon.draw(drawContext.canvas.nativeCanvas)
        }

        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(
                text = stringResource(R.string.app_name),
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Bold,
                color = MiuixTheme.colorScheme.onSurface,
            )
            Text(
                text = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Text(
                text = stringResource(R.string.module_description),
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun AboutAction(
    title: String,
    summary: String? = null,
    busy: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MiuixTheme.textStyles.body1, color = MiuixTheme.colorScheme.onSurface)
            if (summary != null) {
                Spacer(Modifier.size(2.dp))
                Text(
                    text = summary,
                    style = MiuixTheme.textStyles.footnote2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        Spacer(Modifier.size(12.dp))
        if (busy) {
            CircularProgressIndicator(size = 18.dp)
        } else {
            Icon(
                imageVector = ImageVector.vectorResource(R.drawable.ic_lucide_chevron_right),
                contentDescription = null,
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}
