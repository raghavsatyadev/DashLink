package io.github.raghavsatyadev.dashlink.auto

import android.content.Context
import io.github.raghavsatyadev.dashlink.AppRole
import io.github.raghavsatyadev.dashlink.link.LivePreviewHub
import io.github.raghavsatyadev.dashlink.link.PreviewFrame
import io.github.raghavsatyadev.dashlink.pairing.AndroidLink
import io.github.raghavsatyadev.dashlink.pairing.DashLinkController
import kotlinx.coroutines.flow.Flow

/**
 * Unified live JPEG preview stream for Android Auto: either straight out of this phone's
 * [LivePreviewHub] (Dashcam role) or over the paired encrypted link (Client role).
 */
sealed interface LiveFrameSource {
  val frames: Flow<PreviewFrame>

  /** Same-phone Dashcam: subscribes directly to [LivePreviewHub] with zero network hop. */
  class InProcess(private val hub: LivePreviewHub) : LiveFrameSource {
    override val frames: Flow<PreviewFrame> = hub.frames
  }

  /**
   * Client phone: receives `PreviewFrameMsg` JPEGs over [DashLinkController]'s active
   * `SecureChannel` (automatically sending `StartPreview` on subscribe and `StopPreview` on
   * unsubscribe).
   */
  class Remote(private val link: DashLinkController) : LiveFrameSource {
    override val frames: Flow<PreviewFrame> = link.previewFrames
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
