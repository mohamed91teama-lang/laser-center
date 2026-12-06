package com.teama.lasercentering

import android.Manifest
import android.content.pm.PackageManager
import android.hardware.usb.UsbDevice
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.herohan.uvcapp.CameraHelper
import com.herohan.uvcapp.ICameraHelper
import com.serenegiant.usb.IFrameCallback
import com.serenegiant.usb.Size
import com.serenegiant.usb.UVCCamera
import com.teama.lasercentering.databinding.ActivityMainBinding
import org.opencv.android.OpenCVLoader
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var processor: LaserProcessor
    private var cameraHelper: ICameraHelper? = null

    private var currentLang = "en"
    private var settingsVisible = false
    private var currentDevice: UsbDevice? = null
    private var activeSize: Size? = null
    private val isProcessing = AtomicBoolean(false)

    @Volatile
    private var isCameraOpen = false

    @Volatile
    private var permissionDenied = false

    @Volatile
    private var params = LaserParams()

    private val reconnectHandler = Handler(Looper.getMainLooper())
    private val reconnectRunnable = object : Runnable {
        override fun run() {
            if (!isCameraOpen && !permissionDenied) {
                val dev = currentDevice ?: cameraHelper?.deviceList?.firstOrNull()
                if (dev != null) {
                    currentDevice = dev
                    try {
                        cameraHelper?.selectDevice(dev)
                    } catch (_: Exception) {
                    }
                }
            }
            reconnectHandler.postDelayed(this, 2000L)
        }
    }

    private val requestCamPerm = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) initUvcHelper()
        else Toast.makeText(this, "Camera permission is required for OTG", Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (!OpenCVLoader.initLocal()) {
            Toast.makeText(this, "OpenCV failed to load", Toast.LENGTH_LONG).show()
        }

        processor = LaserProcessor()
        binding.rbEn.isChecked = true
        setupControls()
        applyTranslations()
        showNoCamera("noCam")

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            initUvcHelper()
        } else {
            requestCamPerm.launch(Manifest.permission.CAMERA)
        }

        reconnectHandler.postDelayed(reconnectRunnable, 2000L)
    }

    private fun initUvcHelper() {
        val helper = CameraHelper()
        helper.setStateCallback(object : ICameraHelper.StateCallback {
            override fun onAttach(device: UsbDevice) {
                permissionDenied = false
                currentDevice = device
                runOnUiThread {
                    binding.tvCamName.text = device.productName ?: "USB OTG Camera"
                }
                helper.selectDevice(device)
            }

            override fun onDeviceOpen(device: UsbDevice, isFirstOpen: Boolean) {
                helper.openCamera()
            }

            override fun onCameraOpen(device: UsbDevice) {
                isCameraOpen = true
                val sizes = helper.supportedSizeList
                val preferred = sizes?.firstOrNull { it.width == 960 && it.height == 720 }
                    ?: sizes?.firstOrNull { it.width == 640 && it.height == 480 }
                    ?: sizes?.firstOrNull()
                if (preferred != null) {
                    activeSize = preferred
                    helper.previewSize = preferred
                } else {
                    activeSize = helper.previewSize
                }

                helper.setFrameCallback(frameCallback, UVCCamera.PIXEL_FORMAT_NV21)
                helper.startPreview()
            }

            override fun onCameraClose(device: UsbDevice) {
                isCameraOpen = false
                runOnUiThread { showNoCamera("camDisconnected") }
            }

            override fun onDeviceClose(device: UsbDevice) {
                isCameraOpen = false
            }

            override fun onDetach(device: UsbDevice) {
                if (device == currentDevice) {
                    isCameraOpen = false
                    currentDevice = null
                    runOnUiThread {
                        binding.tvCamName.text = "—"
                        showNoCamera("noCam")
                    }
                }
            }

            override fun onCancel(device: UsbDevice) {
                isCameraOpen = false
                permissionDenied = true
                runOnUiThread { showNoCamera("noCam") }
            }
        })
        cameraHelper = helper
    }

    private val frameCallback = IFrameCallback { frame: ByteBuffer ->
        if (!isProcessing.compareAndSet(false, true)) return@IFrameCallback
        try {
            val sz = activeSize ?: return@IFrameCallback
            val res = processor.processNv21(frame, sz.width, sz.height, params)
            runOnUiThread {
                binding.ivCamera.setImageBitmap(res.mainBitmap)
                binding.ivMask.setImageBitmap(res.maskBitmap)
                val t = I18n.get(currentLang)
                binding.tvLiveInfo.text = if (res.detected) {
                    buildString {
                        appendLine(String.format(Locale.US, " dx  : %+.1f px", res.ex))
                        appendLine(String.format(Locale.US, " dy  : %+.1f px", res.ey))
                        appendLine(String.format(Locale.US, " Dist: %.1f px", res.dist))
                        appendLine(String.format(Locale.US, " Area: %d px²", res.area.toInt()))
                        append(" ${t.blobs}: ${res.nTotal}  (✓ ${res.nArea} | ✗ ${res.nShape})")
                    }
                } else {
                    buildString {
                        appendLine(" ${t.noLaser}")
                        append(" ${t.blobs}: ${res.nTotal}  (✓ ${res.nArea} | ✗ ${res.nShape})")
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            isProcessing.set(false)
        }
    }

    private fun showNoCamera(key: String) {
        val en = I18n.EN
        val msg = if (key == "camDisconnected") en.camDisconnected else en.noCam
        binding.ivCamera.setImageBitmap(processor.renderNoCameraBitmap(msg))
        binding.tvLiveInfo.text = I18n.get(currentLang).waitingCam
    }

    private fun setupControls() {
        binding.btnSettings.setOnClickListener {
            settingsVisible = !settingsVisible
            binding.settingsPanel.visibility = if (settingsVisible) View.VISIBLE else View.GONE
            applyTranslations()
        }

        binding.rgLanguage.setOnCheckedChangeListener { _, checkedId ->
            currentLang = if (checkedId == R.id.rbAr) "ar" else "en"
            applyTranslations()
        }

        binding.btnReconnectCam.setOnClickListener {
            permissionDenied = false
            val dev = currentDevice ?: cameraHelper?.deviceList?.firstOrNull()
            if (dev != null) {
                currentDevice = dev
                cameraHelper?.selectDevice(dev)
            } else {
                Toast.makeText(this, I18n.get(currentLang).waitingCam, Toast.LENGTH_SHORT).show()
            }
        }

        binding.sbSaturation.setOnSeekBarChangeListener(simpleSeek { p ->
            params = params.copy(sMin = p)
            binding.tvSatVal.text = p.toString()
        })

        binding.sbMinArea.setOnSeekBarChangeListener(simpleSeek { p ->
            val v = maxOf(1, p)
            params = params.copy(minArea = v)
            binding.tvMinAreaVal.text = v.toString()
        })

        binding.sbRoundness.setOnSeekBarChangeListener(simpleSeek { p ->
            val v = p / 20.0
            params = params.copy(aspectMin = v)
            binding.tvRoundnessVal.text = String.format(Locale.US, "%.2f", v)
        })

        binding.cbFilterShape.setOnCheckedChangeListener { _, isChecked ->
            params = params.copy(filterShape = isChecked)
        }

        binding.sbRoiRadius.setOnSeekBarChangeListener(simpleSeek { p ->
            val v = p + 30
            params = params.copy(roiRadius = v)
            binding.tvRoiVal.text = v.toString()
        })

        binding.sbDeadband.setOnSeekBarChangeListener(simpleSeek { p ->
            params = params.copy(centerTol = p)
            binding.tvDeadbandVal.text = p.toString()
        })
    }

    private fun simpleSeek(onChange: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) = onChange(progress)
        override fun onStartTrackingTouch(seekBar: SeekBar?) {}
        override fun onStopTrackingTouch(seekBar: SeekBar?) {}
    }

    private fun applyTranslations() {
        val t = I18n.get(currentLang)
        title = t.title
        binding.tvHeader.text = t.header
        binding.btnSettings.text = if (settingsVisible) t.settingsClose else t.settingsBtn
        binding.btnSettings.setTextColor(
            ContextCompat.getColor(this, if (settingsVisible) R.color.accent else R.color.text_dim)
        )
        binding.lblLanguage.text = t.language
        binding.lblCamera.text = t.camera
        binding.btnReconnectCam.text = t.selectCam
        binding.lblMaskPreview.text = t.maskPreview
        binding.lblLaserPower.text = t.laserPower
        binding.lblFilterSection.text = t.filterSection
        binding.lblCentering.text = t.centering
        binding.lblSaturation.text = t.saturation
        binding.lblMinArea.text = t.minArea
        binding.lblRoundness.text = t.roundness
        binding.cbFilterShape.text = t.filterCheck
        binding.lblRoiRadius.text = t.roiRadius
        binding.lblDeadband.text = t.deadband
        binding.lblLiveData.text = t.liveData
        binding.tvCredit.text = t.credit
        binding.tvPhone.text = t.phone
    }

    override fun onDestroy() {
        super.onDestroy()
        reconnectHandler.removeCallbacks(reconnectRunnable)
        cameraHelper?.releaseAll()
        cameraHelper = null
    }
}
