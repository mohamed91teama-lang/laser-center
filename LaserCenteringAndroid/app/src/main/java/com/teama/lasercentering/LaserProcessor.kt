package com.teama.lasercentering

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import java.nio.ByteBuffer
import kotlin.math.*

data class LaserParams(
    val sMin: Int = 170,
    val minArea: Int = 20,
    val aspectMin: Double = 0.45,
    val filterShape: Boolean = true,
    val roiRadius: Int = 330,
    val centerTol: Int = 5
)

data class ProcessResult(
    val mainBitmap: Bitmap,
    val maskBitmap: Bitmap,
    val detected: Boolean,
    val ex: Double = 0.0,
    val ey: Double = 0.0,
    val dist: Double = 0.0,
    val area: Double = 0.0,
    val nTotal: Int = 0,
    val nArea: Int = 0,
    val nShape: Int = 0
)

class LaserProcessor {
    companion object {
        const val W = 960
        const val H = 720
        private const val RED_LO_1 = 0.0
        private const val RED_HI_1 = 12.0
        private const val RED_LO_2 = 168.0
        private const val RED_HI_2 = 180.0
        private const val V_MIN = 80.0
    }

    private val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(5.0, 5.0))
    private val cx = W / 2
    private val cy = H / 2

    fun processNv21(
        buffer: ByteBuffer,
        srcWidth: Int,
        srcHeight: Int,
        params: LaserParams
    ): ProcessResult {
        val bytes = ByteArray(buffer.remaining())
        buffer.get(bytes)

        val yuvMat = Mat(srcHeight + srcHeight / 2, srcWidth, CvType.CV_8UC1)
        yuvMat.put(0, 0, bytes)

        val rawBgr = Mat()
        Imgproc.cvtColor(yuvMat, rawBgr, Imgproc.COLOR_YUV2BGR_NV21)
        yuvMat.release()

        val frame = Mat()
        if (srcWidth != W || srcHeight != H) {
            Imgproc.resize(rawBgr, frame, Size(W.toDouble(), H.toDouble()))
            rawBgr.release()
        } else {
            rawBgr.copyTo(frame)
            rawBgr.release()
        }

        val result = processBgrMat(frame, params)
        frame.release()
        return result
    }

    private fun processBgrMat(frame: Mat, params: LaserParams): ProcessResult {
        val hsv = Mat()
        Imgproc.cvtColor(frame, hsv, Imgproc.COLOR_BGR2HSV)

        val m1 = Mat()
        val m2 = Mat()
        val mask = Mat()
        Core.inRange(hsv, Scalar(RED_LO_1, params.sMin.toDouble(), V_MIN), Scalar(RED_HI_1, 255.0, 255.0), m1)
        Core.inRange(hsv, Scalar(RED_LO_2, params.sMin.toDouble(), V_MIN), Scalar(RED_HI_2, 255.0, 255.0), m2)
        Core.bitwise_or(m1, m2, mask)
        m1.release()
        m2.release()
        hsv.release()

        Imgproc.GaussianBlur(mask, mask, Size(5.0, 5.0), 0.0)
        Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_OPEN, kernel)
        Imgproc.morphologyEx(mask, mask, Imgproc.MORPH_CLOSE, kernel)

        // ROI crop
        val roi = Mat.zeros(mask.size(), CvType.CV_8UC1)
        Imgproc.circle(roi, Point(cx.toDouble(), cy.toDouble()), params.roiRadius, Scalar(255.0), -1)
        Core.bitwise_and(mask, roi, mask)
        roi.release()

        // Guides
        Imgproc.circle(frame, Point(cx.toDouble(), cy.toDouble()), params.roiRadius, Scalar(180.0, 180.0, 60.0), 1, Imgproc.LINE_AA)
        Imgproc.circle(frame, Point(cx.toDouble(), cy.toDouble()), params.centerTol, Scalar(255.0, 255.0, 0.0), 2, Imgproc.LINE_AA)
        Imgproc.drawMarker(frame, Point(cx.toDouble(), cy.toDouble()), Scalar(255.0, 255.0, 0.0), Imgproc.MARKER_CROSS, 15, 1)

        // Find contours
        val cnts = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        Imgproc.findContours(mask.clone(), cnts, hierarchy, Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
        hierarchy.release()

        var best: MatOfPoint? = null
        var bestArea = 0.0
        var nArea = 0
        var nShape = 0

        for (c in cnts) {
            val area = Imgproc.contourArea(c)
            if (area < params.minArea) continue
            nArea++
            if (params.filterShape) {
                val rect = Imgproc.boundingRect(c)
                if (rect.width == 0 || rect.height == 0) continue
                val ratio = min(rect.width, rect.height).toDouble() / max(rect.width, rect.height).toDouble()
                if (ratio < params.aspectMin) {
                    nShape++
                    continue
                }
            }
            if (area > bestArea) {
                bestArea = area
                best = c
            }
        }

        var detected = false
        var ex = 0.0
        var ey = 0.0
        var dist = 0.0

        if (best != null) {
            val moments = Imgproc.moments(best)
            if (moments.m00 != 0.0) {
                detected = true
                val bx = moments.m10 / moments.m00
                val by = moments.m01 / moments.m00
                ex = bx - cx
                ey = by - cy
                dist = hypot(ex, ey)
                val centered = dist <= params.centerTol

                val (leftAct, rightAct) = getScrewActions(ex, ey, params.centerTol)
                val color = if (centered) Scalar(0.0, 220.0, 0.0) else Scalar(0.0, 60.0, 255.0)

                Imgproc.drawContours(frame, listOf(best), -1, color, 1)
                val c2f = MatOfPoint2f(*best.toArray())
                val centerPt = Point()
                val radiusArr = FloatArray(1)
                Imgproc.minEnclosingCircle(c2f, centerPt, radiusArr)
                c2f.release()

                Imgproc.circle(frame, centerPt, radiusArr[0].toInt() + 4, color, 2, Imgproc.LINE_AA)
                val bi = Point(bx.roundToInt().toDouble(), by.roundToInt().toDouble())
                Imgproc.circle(frame, bi, 3, color, -1)

                if (!centered) {
                    Imgproc.arrowedLine(
                        frame, bi, Point(cx.toDouble(), cy.toDouble()),
                        Scalar(0.0, 200.0, 255.0), 2, Imgproc.LINE_AA, 0, 0.20
                    )
                }

                drawHud(frame, centered, leftAct, rightAct)
            }
        }

        if (!detected) {
            Imgproc.putText(
                frame, "NO LASER IN ROI", Point(10.0, 28.0),
                Imgproc.FONT_HERSHEY_SIMPLEX, 0.7, Scalar(0.0, 60.0, 255.0), 2, Imgproc.LINE_AA
            )
        }

        // Watermark
        Imgproc.putText(
            frame, "M. teama  |  01093087546", Point(10.0, (H - 10).toDouble()),
            Imgproc.FONT_HERSHEY_SIMPLEX, 0.45, Scalar(150.0, 150.0, 150.0), 1, Imgproc.LINE_AA
        )

        // Main Bitmap
        val rgba = Mat()
        Imgproc.cvtColor(frame, rgba, Imgproc.COLOR_BGR2RGBA)
        val mainBmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(rgba, mainBmp)
        rgba.release()

        // Small mask Bitmap (160x120)
        val maskSmall = Mat()
        Imgproc.resize(mask, maskSmall, Size(160.0, 120.0))
        val maskRgba = Mat()
        Imgproc.cvtColor(maskSmall, maskRgba, Imgproc.COLOR_GRAY2RGBA)
        val maskBmp = Bitmap.createBitmap(160, 120, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(maskRgba, maskBmp)
        maskSmall.release()
        maskRgba.release()
        mask.release()

        for (c in cnts) c.release()

        return ProcessResult(
            mainBitmap = mainBmp,
            maskBitmap = maskBmp,
            detected = detected,
            ex = ex,
            ey = ey,
            dist = dist,
            area = bestArea,
            nTotal = cnts.size,
            nArea = nArea,
            nShape = nShape
        )
    }

    private fun getScrewActions(ex: Double, ey: Double, tol: Int): Pair<String?, String?> {
        if (abs(ex) <= tol && abs(ey) <= tol) return Pair(null, null)
        val isLeft = ex < -tol
        val isRight = ex > tol
        val isTop = ey < -tol
        val isBottom = ey > tol
        var l: String? = null
        var r: String? = null
        when {
            isLeft && isTop -> l = "CCW"
            isRight && isTop -> r = "CCW"
            isLeft && isBottom -> l = "CW"
            isRight && isBottom -> r = "CW"
            isTop -> { l = "CCW"; r = "CCW" }
            isBottom -> { l = "CW"; r = "CW" }
            isLeft -> { l = "CW"; r = "CCW" }
            isRight -> { l = "CCW"; r = "CW" }
        }
        return Pair(l, r)
    }

    private fun drawHud(frame: Mat, centered: Boolean, leftAct: String?, rightAct: String?) {
        val hudW = 480
        val hudH = 100
        val hudX = (W - hudW) / 2
        val hudY = H - hudH - 10

        val overlay = frame.clone()
        Imgproc.rectangle(
            overlay,
            Point(hudX.toDouble(), hudY.toDouble()),
            Point((hudX + hudW).toDouble(), (hudY + hudH).toDouble()),
            Scalar(20.0, 20.0, 20.0), -1
        )
        Core.addWeighted(overlay, 0.88, frame, 0.12, 0.0, frame)
        overlay.release()

        Imgproc.rectangle(
            frame,
            Point(hudX.toDouble(), hudY.toDouble()),
            Point((hudX + hudW).toDouble(), (hudY + hudH).toDouble()),
            Scalar(120.0, 120.0, 120.0), 1
        )

        if (centered) {
            Imgproc.putText(
                frame, "CENTERED", Point((hudX + 130).toDouble(), (hudY + 65).toDouble()),
                Imgproc.FONT_HERSHEY_SIMPLEX, 1.4, Scalar(0.0, 220.0, 0.0), 3, Imgproc.LINE_AA
            )
            Imgproc.putText(
                frame, "OK", Point((hudX + 380).toDouble(), (hudY + 65).toDouble()),
                Imgproc.FONT_HERSHEY_SIMPLEX, 1.0, Scalar(0.0, 220.0, 0.0), 2, Imgproc.LINE_AA
            )
        } else {
            Imgproc.line(
                frame,
                Point((hudX + hudW / 2).toDouble(), (hudY + 10).toDouble()),
                Point((hudX + hudW / 2).toDouble(), (hudY + hudH - 10).toDouble()),
                Scalar(80.0, 80.0, 80.0), 1
            )

            // Left Screw
            Imgproc.putText(
                frame, "LEFT SCREW", Point((hudX + 20).toDouble(), (hudY + 30).toDouble()),
                Imgproc.FONT_HERSHEY_DUPLEX, 0.6, Scalar(180.0, 180.0, 180.0), 1, Imgproc.LINE_AA
            )
            val lColor = if (leftAct != null) Scalar(0.0, 255.0, 255.0) else Scalar(100.0, 100.0, 100.0)
            if (leftAct != null) {
                Imgproc.putText(
                    frame, leftAct, Point((hudX + 20).toDouble(), (hudY + 70).toDouble()),
                    Imgproc.FONT_HERSHEY_DUPLEX, 0.85, lColor, 2, Imgproc.LINE_AA
                )
                drawScrewArrow(frame, hudX + 130, hudY + 58, leftAct, lColor)
            } else {
                Imgproc.putText(
                    frame, "OK", Point((hudX + 20).toDouble(), (hudY + 70).toDouble()),
                    Imgproc.FONT_HERSHEY_DUPLEX, 0.85, lColor, 2, Imgproc.LINE_AA
                )
            }

            // Right Screw
            Imgproc.putText(
                frame, "RIGHT SCREW", Point((hudX + 260).toDouble(), (hudY + 30).toDouble()),
                Imgproc.FONT_HERSHEY_DUPLEX, 0.6, Scalar(180.0, 180.0, 180.0), 1, Imgproc.LINE_AA
            )
            val rColor = if (rightAct != null) Scalar(0.0, 255.0, 255.0) else Scalar(100.0, 100.0, 100.0)
            if (rightAct != null) {
                Imgproc.putText(
                    frame, rightAct, Point((hudX + 260).toDouble(), (hudY + 70).toDouble()),
                    Imgproc.FONT_HERSHEY_DUPLEX, 0.85, rColor, 2, Imgproc.LINE_AA
                )
                drawScrewArrow(frame, hudX + 370, hudY + 58, rightAct, rColor)
            } else {
                Imgproc.putText(
                    frame, "OK", Point((hudX + 260).toDouble(), (hudY + 70).toDouble()),
                    Imgproc.FONT_HERSHEY_DUPLEX, 0.85, rColor, 2, Imgproc.LINE_AA
                )
            }
        }
    }

    private fun drawScrewArrow(frame: Mat, cx: Int, cy: Int, action: String, color: Scalar) {
        val r = 16.0
        val thickness = 2
        val headLen = 7.0
        val headAngle = Math.toRadians(30.0)

        Imgproc.ellipse(
            frame, Point(cx.toDouble(), cy.toDouble()), Size(r, r),
            0.0, 200.0, 340.0, color, thickness, Imgproc.LINE_AA
        )

        val tipDeg: Double
        val dx: Double
        val dy: Double
        if (action == "CW") {
            tipDeg = 340.0
            val ar = Math.toRadians(tipDeg)
            dx = -sin(ar)
            dy = cos(ar)
        } else {
            tipDeg = 200.0
            val ar = Math.toRadians(tipDeg)
            dx = sin(ar)
            dy = -cos(ar)
        }

        val tipX = cx + r * cos(Math.toRadians(tipDeg))
        val tipY = cy + r * sin(Math.toRadians(tipDeg))
        val backAngle = atan2(-dy, -dx)

        val p1X = tipX + headLen * cos(backAngle + headAngle)
        val p1Y = tipY + headLen * sin(backAngle + headAngle)
        val p2X = tipX + headLen * cos(backAngle - headAngle)
        val p2Y = tipY + headLen * sin(backAngle - headAngle)

        Imgproc.line(frame, Point(tipX, tipY), Point(p1X, p1Y), color, thickness, Imgproc.LINE_AA)
        Imgproc.line(frame, Point(tipX, tipY), Point(p2X, p2Y), color, thickness, Imgproc.LINE_AA)
    }

    fun renderNoCameraBitmap(message: String): Bitmap {
        val frame = Mat.zeros(H, W, CvType.CV_8UC4)
        Imgproc.putText(
            frame, message, Point((W / 2 - 140).toDouble(), (H / 2).toDouble()),
            Imgproc.FONT_HERSHEY_SIMPLEX, 1.1, Scalar(220.0, 60.0, 60.0, 255.0), 2, Imgproc.LINE_AA
        )
        Imgproc.putText(
            frame, "Plug in USB OTG Camera", Point((W / 2 - 140).toDouble(), (H / 2 + 40).toDouble()),
            Imgproc.FONT_HERSHEY_SIMPLEX, 0.6, Scalar(160.0, 160.0, 160.0, 255.0), 1, Imgproc.LINE_AA
        )
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(frame, bmp)
        frame.release()
        return bmp
    }
}
