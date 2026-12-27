package io.github.raghavsatyadev.dashlink.ui.companion

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import dev.nucleusframework.mediaplayer.VideoPlayerState
import dev.nucleusframework.mediaplayer.VideoPlayerSurface

@Composable
internal actual fun ClipPicture(player: VideoPlayerState, path: String, modifier: Modifier) = VideoPlayerSurface(player, modifier)
