package io.github.ceratoos

import org.json.JSONObject

/** Liga os serviços (GPS, música, notificações) à tela. */
object Bus {
    @Volatile var sink: ((String, JSONObject) -> Unit)? = null
    @Volatile var lastMedia: JSONObject? = null

    fun emit(type: String, data: JSONObject) {
        if (type == "media") lastMedia = data
        sink?.invoke(type, data)
    }
}
