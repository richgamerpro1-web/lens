package com.sociallens.ai.ui

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.sociallens.ai.AppContainer
import com.sociallens.ai.SocialLensApp

/** Creates a ViewModel with its dependencies from the [AppContainer]. */
@Composable
inline fun <reified VM : ViewModel> appViewModel(
    crossinline create: (AppContainer) -> VM,
): VM = viewModel(
    factory = viewModelFactory {
        initializer { create((this[APPLICATION_KEY] as SocialLensApp).container) }
    },
)
