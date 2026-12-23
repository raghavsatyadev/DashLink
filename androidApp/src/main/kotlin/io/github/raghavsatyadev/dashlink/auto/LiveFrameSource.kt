package io.github.raghavsatyadev.dashlink.auto

import android.content.Context
import io.github.raghavsatyadev.dashlink.AppRole
import io.github.raghavsatyadev.dashlink.link.LivePreviewHub
import io.github.raghavsatyadev.dashlink.link.PeerKind
import io.github.raghavsatyadev.dashlink.link.PreviewFrame
import io.github.raghavsatyadev.dashlink.pairing.AndroidLink
import io.github.raghavsatyadev.dashlink.pairing.DashLinkController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest

/**
 * Unified live JPEG preview stream for Android Auto: either straight out of this phone's
 * [LivePreviewHub] (Dashcam role) or over the paired encrypted link for the shown dashcam tab.
 */
sealed interface LiveFrameSource {
  val frames: Flow<PreviewFrame>

  /** Same-phone Dashcam: subscribes directly to [LivePreviewHub] with zero network hop. */
  class InProcess(private val hub: LivePreviewHub) : LiveFrameSource {
    override val frames: Flow<PreviewFrame> = hub.frames
  }

  /**
   * Client phone: receives `PreviewFrameMsg` JPEGs over [DashLinkController]'s session for the
   * currently shown dashcam tab.
   */
  @OptIn(ExperimentalCoroutinesApi::class)
  class Remote(private val link: DashLinkController) : LiveFrameSource {
    override val frames: Flow<PreviewFrame> =
      combine(link.peers, link.activeDashcamId) { peers, active ->
          val dashcams = peers.filter { it.kind == PeerKind.Dashcam }
          (if (active != null) dashcams.firstOrNull { it.id == active } else null)?.id ?: dashcams.firstOrNull()?.id
        }
        .distinctUntilChanged()
        .flatMapLatest { id -> if (id != null) link.previewFrames(id) else emptyFlow() }
  }

  companion object {
    fun forRole(context: Context, role: AppRole?): LiveFrameSource {
      val link = AndroidLink.get(context)
      return if (role == AppRole.Dashcam) {
        InProcess(link.preview)
      } else {
        Remote(link.controller)
      }
    }
  }
}
