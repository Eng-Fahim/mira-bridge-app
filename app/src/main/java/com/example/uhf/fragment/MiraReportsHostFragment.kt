package com.example.uhf.fragment

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ComposeView
import androidx.fragment.app.Fragment
import com.example.uhf.ui.reports.attachMiraReportsProScreen

class MiraReportsHostFragment : Fragment() {

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            attachMiraReportsProScreen(
                composeView = this,
                onNavigateBack = {
                    if (isAdded) {
                        parentFragmentManager.popBackStack()
                    }
                },
                onOpenScannerForSerial = null
            )
        }
    }
}
