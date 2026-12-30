package dev.casttoall.app.ui

import android.app.Activity
import android.view.LayoutInflater
import android.view.View
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import dev.casttoall.app.R
import dev.casttoall.app.cast.CastDevice
import dev.casttoall.app.cast.CastManager
import dev.casttoall.app.cast.CastProtocol
import dev.casttoall.app.cast.DiscoveryUiState
import dev.casttoall.app.databinding.ItemDeviceBinding
import dev.casttoall.app.databinding.SheetDevicePickerBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Bottom sheet listing live-discovered Chromecast, AirPlay, and DLNA devices. */
class DevicePickerSheet(
    private val activity: Activity,
    private val castManager: CastManager,
    mediaTitle: String,
    private val scope: CoroutineScope,
    private val onPick: (CastProtocol, CastDevice) -> Unit,
) {
    private val binding = SheetDevicePickerBinding.inflate(LayoutInflater.from(activity))
    private val dialog = BottomSheetDialog(activity, R.style.Theme_CastToAll_BottomSheet).apply {
        setContentView(binding.root)
        setCanceledOnTouchOutside(true)
    }
    private var collectJob: Job? = null

    init {
        binding.sheetTitle.text = activity.getString(R.string.sheet_title_with_media, mediaTitle)
        binding.sheetSubtitle.text = activity.getString(R.string.sheet_title)
        binding.sheetCloseButton.setOnClickListener { dialog.dismiss() }
    }

    fun show() {
        dialog.setOnDismissListener {
            collectJob?.cancel()
            collectJob = null
        }
        dialog.setOnShowListener {
            dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
            dialog.behavior.skipCollapsed = true
        }
        collectJob = scope.launch {
            castManager.discovery.collect { ui -> render(ui) }
        }
        dialog.show()
    }

    private fun render(ui: DiscoveryUiState) {
        binding.sheetDevices.removeAllViews()
        val inflater = LayoutInflater.from(activity)
        for (device in ui.devices) {
            val row = ItemDeviceBinding.inflate(inflater, binding.sheetDevices, false)
            row.deviceName.text = device.name
            row.deviceDetail.text = device.detail
            row.deviceProtocol.text = protocolLabel(device.protocol)
            row.root.setOnClickListener {
                dialog.dismiss()
                onPick(device.protocol, device)
            }
            binding.sheetDevices.addView(row.root)
        }
        val scanningText = activity.getString(R.string.sheet_scanning)
        val notes = ui.notes.joinToString("\n")
        val status = when {
            ui.devices.isEmpty() && notes.isNotEmpty() ->
                notes + if (ui.scanning) "\n$scanningText" else ""
            ui.devices.isEmpty() && ui.scanComplete -> activity.getString(R.string.sheet_no_devices)
            ui.devices.isEmpty() -> scanningText
            ui.scanning && !ui.scanComplete -> scanningText
            notes.isNotEmpty() -> notes
            else -> ""
        }
        binding.sheetStatus.text = status
        binding.sheetStatus.visibility = if (status.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun protocolLabel(protocol: CastProtocol): String = when (protocol) {
        CastProtocol.GOOGLE_CAST -> activity.getString(R.string.protocol_google_cast)
        CastProtocol.AIRPLAY -> activity.getString(R.string.protocol_airplay)
        CastProtocol.DLNA -> activity.getString(R.string.protocol_dlna)
    }
}
