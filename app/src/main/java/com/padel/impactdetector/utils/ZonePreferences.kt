package com.padel.impactdetector.utils

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first

// DataStore extension
val Context.zoneDataStore by preferencesDataStore(name = "zone_prefs")

/**
 * Guarda e recupera as posições das guias visuais (normalizadas 0f..1f)
 * relativas ao tamanho do ecrã, para persistir entre sessões.
 *
 * Cada zona é definida por 4 pontos (x,y) normalizados.
 * floor = chão  |  glass = vidro
 */
object ZonePreferences {

    // 4 pontos × 2 coordenadas × 2 zonas = 16 chaves
    private fun key(zone: String, idx: Int, axis: String) =
        floatPreferencesKey("${zone}_${idx}_$axis")

    // Valores padrão sensatos para um campo de padel filmado de lado
    // (normalizados — 0f = topo/esquerda, 1f = fundo/direita)
    val defaultFloor = listOf(
        0.05f to 0.85f,   // canto inferior esquerdo
        0.95f to 0.85f,   // canto inferior direito
        0.95f to 0.95f,   // canto inferior direito (fundo)
        0.05f to 0.95f,   // canto inferior esquerdo (fundo)
    )

    val defaultGlass = listOf(
        0.70f to 0.30f,   // canto superior esquerdo do vidro
        0.95f to 0.30f,   // canto superior direito do vidro
        0.95f to 0.85f,   // canto inferior direito do vidro
        0.70f to 0.85f,   // canto inferior esquerdo do vidro
    )

    suspend fun saveZone(context: Context, zone: String, pts: List<Pair<Float, Float>>) {
        context.zoneDataStore.edit { prefs ->
            pts.forEachIndexed { i, (x, y) ->
                prefs[key(zone, i, "x")] = x
                prefs[key(zone, i, "y")] = y
            }
        }
    }

    suspend fun loadZone(
        context: Context,
        zone: String,
        default: List<Pair<Float, Float>>
    ): List<Pair<Float, Float>> {
        val prefs = context.zoneDataStore.data.first()
        return default.mapIndexed { i, (dx, dy) ->
            (prefs[key(zone, i, "x")] ?: dx) to (prefs[key(zone, i, "y")] ?: dy)
        }
    }
}
