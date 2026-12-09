/*
 * Copyright 2026 DevOps Solutions Kamil Kiewisz
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package pl.devopssolutions.aicommitall.ai

import com.google.gson.JsonObject
import com.google.gson.JsonParser

internal data class AirCommitRoute(val agent: String, val target: String, val surface: String)

internal data class AirCommitModel(val id: String, val name: String, val lowEffort: Boolean)

internal data class AirCommitSelection(val route: AirCommitRoute, val model: String?, val lowEffort: Boolean) {
    fun profile(explicit: JsonObject?): JsonObject {
        val profile = explicit?.deepCopy() ?: JsonObject().apply {
            addProperty("agentId", route.agent)
            addProperty("launchTargetId", route.target)
            addProperty("interactionSurfaceId", route.surface)
        }
        val preferences = profile.getAsJsonObject("generationPreferences") ?: JsonObject()
        if (model != null && !preferences.has("modelId")) preferences.addProperty("modelId", model)
        if (lowEffort && !preferences.has("reasoningEffort") && preferences.get("modelId")?.asString == model) {
            preferences.addProperty("reasoningEffort", "LOW")
        }
        if (preferences.size() > 0) profile.add("generationPreferences", preferences)
        return profile
    }
}

internal fun parseAirCommitProfile(encoded: String): JsonObject = JsonParser.parseString(encoded).asJsonObject

internal suspend fun selectAirCommitProfile(
    routes: Collection<AirCommitRoute>,
    explicit: AirCommitRoute?,
    preferredAgent: String?,
    menu: suspend (AirCommitRoute) -> List<AirCommitModel>?,
): AirCommitSelection? {
    val ordered = if (explicit != null) {
        routes.filter { it == explicit }
    } else {
        routes.sortedWith(
            compareByDescending<AirCommitRoute> { it.agent == "codex" }
                .thenByDescending { it.agent == preferredAgent }
                .thenByDescending { it.surface == "native" },
        )
    }
    return ordered.firstNotNullOfOrNull { route ->
        val models = menu(route) ?: return@firstNotNullOfOrNull explicit?.let { AirCommitSelection(it, null, false) }
        val model = models.firstOrNull {
            when (route.agent) {
                "codex" -> it.id == "gpt-6-luna"
                "claude" -> haiku.containsMatchIn("${it.id} ${it.name}")
                else -> inexpensiveTier.containsMatchIn("${it.id} ${it.name}")
            }
        }
        val low = route.agent == "codex" && model?.lowEffort == true
        if (explicit == null && route.agent == "codex" && !low) null else AirCommitSelection(route, model?.id, low)
    }
}

private val haiku = Regex("""(?i)\bhaiku\b""")
private val inexpensiveTier = Regex("""(?i)\b(flash|haiku|lite|mini)\b""")
