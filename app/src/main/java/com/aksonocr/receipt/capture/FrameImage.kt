package com.aksonocr.receipt.capture

/**
 * One analysed camera frame: luma plus an optional **saturation** channel.
 *
 * Saturation is what separates a white receipt from a bright arm or a beige wall: both can have
 * almost the same luma, but only the receipt is colourless. It is optional so the gate still works
 * from a plain [GrayImage] (unit tests, stills decoded from a Bitmap without chroma).
 */
data class FrameImage(val gray: GrayImage, val saturation: GrayImage? = null)
