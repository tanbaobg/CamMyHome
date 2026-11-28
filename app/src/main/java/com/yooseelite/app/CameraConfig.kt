package com.yooseelite.app

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class CameraPreset(
    val id: String,
    val name: String
)

class CameraConfig(context: Context) {
    private val prefs = context.getSharedPreferences("yoosee_lite_prefs", Context.MODE_PRIVATE)

    var ip: String
        get() = prefs.getString("ip", "") ?: ""
        set(v) = prefs.edit().putString("ip", v.trim()).apply()

    var username: String
        get() = prefs.getString("user", "admin") ?: "admin"
        set(v) = prefs.edit().putString("user", v.trim()).apply()

    var password: String
        get() = prefs.getString("pass", "") ?: ""
        set(v) = prefs.edit().putString("pass", v).apply()

    var rtspPort: Int
        get() = prefs.getInt("rtsp_port", 554)
        set(v) = prefs.edit().putInt("rtsp_port", v).apply()

    var onvifPort: Int
        get() = prefs.getInt("onvif_port", 5000)
        set(v) = prefs.edit().putInt("onvif_port", v).apply()

    var isHd: Boolean
        get() = prefs.getBoolean("is_hd", true)
        set(v) = prefs.edit().putBoolean("is_hd", v).apply()

    fun isConfigured(): Boolean = ip.isNotBlank() && password.isNotBlank()

    fun getRtspUrl(): String {
        val encUser = URLEncoder.encode(username, "UTF-8")
        val encPass = URLEncoder.encode(password, "UTF-8")
        val path = if (isHd) "onvif1" else "onvif2"
        return "rtsp://$encUser:$encPass@$ip:$rtspPort/$path"
    }

    fun getPresets(): MutableList<CameraPreset> {
        val raw = prefs.getString("presets_json", null) ?: return mutableListOf()
        val list = mutableListOf<CameraPreset>()
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            list.add(CameraPreset(obj.getString("id"), obj.getString("name")))
        }
        return list
    }

    fun savePresets(presets: List<CameraPreset>) {
        val arr = JSONArray()
        presets.forEach {
            val obj = JSONObject()
            obj.put("id", it.id)
            obj.put("name", it.name)
            arr.put(obj)
        }
        prefs.edit().putString("presets_json", arr.toString()).apply()
    }

    fun exportShareCode(): String {
        val root = JSONObject()
        root.put("ip", ip)
        root.put("user", username)
        root.put("pass", password)
        root.put("rtsp", rtspPort)
        root.put("onvif", onvifPort)
        val arr = JSONArray()
        getPresets().forEach {
            val o = JSONObject()
            o.put("id", it.id)
            o.put("name", it.name)
            arr.put(o)
        }
        root.put("presets", arr)
        val b64 = Base64.encodeToString(root.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return "CAMSHARE://$b64"
    }

    fun importShareCode(code: String): Boolean {
        return try {
            val clean = code.trim().removePrefix("CAMSHARE://")
            val json = String(Base64.decode(clean, Base64.DEFAULT), Charsets.UTF_8)
            val root = JSONObject(json)
            ip = root.getString("ip")
            username = root.optString("user", "admin")
            password = root.getString("pass")
            rtspPort = root.optInt("rtsp", 554)
            onvifPort = root.optInt("onvif", 5000)
            val arr = root.optJSONArray("presets")
            if (arr != null) {
                val list = mutableListOf<CameraPreset>()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    list.add(CameraPreset(o.getString("id"), o.getString("name")))
                }
                savePresets(list)
            }
            isConfigured()
        } catch (_: Exception) {
            false
        }
    }
}
