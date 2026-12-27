package io.github.raghavsatyadev.dashlink.editor

/** Frames looked at: about 10 a second. */
const val FACE_SAMPLE_MS = 100L
/** Longest side a frame is shrunk to before detection; faces in dashcam footage are small. */
const val FACE_FRAME_MAX_SIDE = 1280
/** YuNet score below the usual 0.9: a blur too many costs less than a face left showing. */
const val FACE_SCORE_THRESHOLD = 0.6f

/** A detector's pixel box as part of a [frameWidth] x [frameHeight] frame, or null when outside it. */
fun faceRect(x: Double, y: Double, width: Double, height: Double, frameWidth: Int, frameHeight: Int): NormRect? {
  val left = (x / frameWidth).toFloat().coerceIn(0f, 1f)
  val top = (y / frameHeight).toFloat().coerceIn(0f, 1f)
  val right = ((x + width) / frameWidth).toFloat().coerceIn(0f, 1f)
  val bottom = ((y + height) / frameHeight).toFloat().coerceIn(0f, 1f)
  return if (right > left && bottom > top) NormRect(left, top, right, bottom) else null
}
