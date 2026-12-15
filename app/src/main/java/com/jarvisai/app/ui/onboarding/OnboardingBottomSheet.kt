package com.jarvisai.app.ui.onboarding

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.jarvisai.app.R
import com.jarvisai.app.databinding.BottomSheetOnboardingBinding
import com.jarvisai.app.ui.activities.SettingsActivity
import com.jarvisai.app.utils.SecurePrefs

class OnboardingBottomSheet : BottomSheetDialogFragment() {

    private var _binding: BottomSheetOnboardingBinding? = null
    private val binding get() = _binding!!

    private var currentStep = 0

    override fun getTheme(): Int = R.style.Theme_JarvisAI_BottomSheet

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = BottomSheetOnboardingBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        isCancelable = false
        updateUiForStep()

        binding.btnStepAction.setOnClickListener {
            handleAction()
        }

        binding.btnStepSkip.setOnClickListener {
            nextStep()
        }
    }

    override fun onResume() {
        super.onResume()
        // If we came back from settings, auto-advance if permission was granted
        if (currentStep == 0 && Settings.canDrawOverlays(requireContext())) {
            nextStep()
        } else if (currentStep == 1 && isAccessibilityEnabled()) {
            nextStep()
        }
    }

    private fun handleAction() {
        when (currentStep) {
            0 -> {
                // Overlay
                if (!Settings.canDrawOverlays(requireContext())) {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${requireContext().packageName}")
                        )
                    )
                } else {
                    nextStep()
                }
            }
            1 -> {
                // Accessibility
                if (!isAccessibilityEnabled()) {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } else {
                    nextStep()
                }
            }
            2 -> {
                // API Key / Finish
                SecurePrefs.setFirstLaunchDone(requireContext())
                startActivity(Intent(requireContext(), SettingsActivity::class.java))
                dismiss()
            }
        }
    }

    private fun nextStep() {
        if (currentStep < 2) {
            currentStep++
            updateUiForStep()
        } else {
            SecurePrefs.setFirstLaunchDone(requireContext())
            dismiss()
        }
    }

    private fun updateUiForStep() {
        binding.textStepMeta.text = getString(
            R.string.onboarding_step_of,
            currentStep + 1,
            STEP_COUNT
        )
        binding.textStepSection.setText(R.string.onboarding_section_permissions)
        binding.btnStepSkip.setText(R.string.onboarding_skip)

        when (currentStep) {
            0 -> {
                binding.imgStepIcon.setImageResource(R.drawable.ic_overlay)
                binding.textStepTitle.setText(R.string.onboarding_overlay_title)
                binding.textStepDesc.setText(R.string.onboarding_overlay_desc)
                binding.textStepNote.setText(R.string.onboarding_overlay_note)
                binding.btnStepAction.setText(R.string.onboarding_overlay_action)
                binding.textStepNext.setText(R.string.onboarding_overlay_next)
            }
            1 -> {
                binding.imgStepIcon.setImageResource(R.drawable.ic_accessibility)
                binding.textStepTitle.setText(R.string.onboarding_accessibility_title)
                binding.textStepDesc.setText(R.string.onboarding_accessibility_desc)
                binding.textStepNote.setText(R.string.onboarding_accessibility_note)
                binding.btnStepAction.setText(R.string.onboarding_accessibility_action)
                binding.textStepNext.setText(R.string.onboarding_accessibility_next)
            }
            2 -> {
                binding.imgStepIcon.setImageResource(R.drawable.ic_lock)
                binding.textStepSection.setText(R.string.onboarding_section_api_key)
                binding.textStepTitle.setText(R.string.onboarding_key_title)
                binding.textStepDesc.setText(R.string.onboarding_key_desc)
                binding.textStepNote.setText(R.string.onboarding_key_note)
                binding.btnStepAction.setText(R.string.onboarding_key_action)
                binding.btnStepSkip.setText(R.string.onboarding_skip_last)
                binding.textStepNext.setText(R.string.onboarding_key_next)
            }
        }
        updateIndicators()
    }

    private fun updateIndicators() {
        binding.rowStepIndicator.removeAllViews()
        for (i in 0 until STEP_COUNT) {
            val color = when {
                i < currentStep -> R.color.good
                i == currentStep -> R.color.accent
                else -> R.color.line
            }
            val segment = View(requireContext()).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(0, dpToPx(3), 1f).apply {
                    marginEnd = if (i == STEP_COUNT - 1) 0 else dpToPx(4)
                }
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dpToPx(2).toFloat()
                    setColor(requireContext().getColor(color))
                }
            }
            binding.rowStepIndicator.addView(segment)
        }
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * resources.displayMetrics.density).toInt()
    }

    private fun isAccessibilityEnabled(): Boolean {
        val service = "${requireContext().packageName}/com.jarvisai.app.service.JarvisAccessibilityService"
        val enabledServices = Settings.Secure.getString(
            requireContext().contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabledServices.split(':').any { it.equals(service, ignoreCase = true) }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        const val TAG = "OnboardingBottomSheet"
        private const val STEP_COUNT = 3
    }
}
