package com.sociallens.ai.ui.favorites

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.sociallens.ai.AppContainer
import com.sociallens.ai.R
import com.sociallens.ai.data.db.FavoriteEntity
import com.sociallens.ai.ui.components.AppTopBar
import com.sociallens.ai.ui.components.IconAction
import com.sociallens.ai.ui.components.ImageCard
import com.sociallens.ai.ui.components.LoadingState
import com.sociallens.ai.ui.components.MessageState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class FavoritesViewModel(private val container: AppContainer) : ViewModel() {
    /** Null until the database has answered. */
    val favorites: StateFlow<List<FavoriteEntity>?> = container.favorites.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun remove(favorite: FavoriteEntity) {
        viewModelScope.launch { container.favorites.remove(favorite.imageId) }
    }
}

@Composable
fun FavoritesScreen(viewModel: FavoritesViewModel) {
    val favorites by viewModel.favorites.collectAsStateWithLifecycle()
    Scaffold(topBar = { AppTopBar(stringResource(R.string.tab_favorites)) }) { padding ->
        val items = favorites
        when {
            items == null -> LoadingState(Modifier.padding(padding))
            items.isEmpty() -> MessageState(
                R.drawable.ic_favorite_border,
                stringResource(R.string.favorites_empty_title),
                stringResource(R.string.favorites_empty_text),
                Modifier.padding(padding),
            )
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 136.dp),
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(items, key = { it.imageId }) { favorite ->
                    ImageCard(
                        thumbnailUrl = favorite.thumbnailUrl,
                        platform = favorite.platform,
                        caption = favorite.caption,
                        sourceUrl = favorite.sourceUrl,
                        author = favorite.author,
                        postedAt = favorite.postedAt,
                        score = favorite.score,
                        matchType = favorite.matchType,
                    ) {
                        IconAction(
                            R.drawable.ic_favorite,
                            R.string.action_remove_favorite,
                            { viewModel.remove(favorite) },
                        )
                    }
                }
            }
        }
    }
}
