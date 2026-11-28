package com.yooseelite.app

import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class OnvifPtzClient {

    fun move(ip: String, port: Int, user: String, pass: String, x: Float, y: Float, callback: (Boolean, String) -> Unit) {
        val body = """
            <tptz:ContinuousMove xmlns:tptz="http://www.onvif.org/ver20/ptz/wsdl" xmlns:tt="http://www.onvif.org/ver10/schema">
              <tptz:ProfileToken>IPCProfilesToken0</tptz:ProfileToken>
              <tptz:Velocity>
                <tt:PanTilt x="$x" y="$y" space="http://www.onvif.org/ver10/tptz/PanTiltSpaces/VelocityGenericSpace"/>
              </tptz:Velocity>
            </tptz:ContinuousMove>
        """.trimIndent()
        sendSoap(ip, port, "/onvif/ptz_service", user, pass, body, callback)
    }

    fun stop(ip: String, port: Int, user: String, pass: String, callback: (Boolean, String) -> Unit) {
        val body = """
            <tptz:Stop xmlns:tptz="http://www.onvif.org/ver20/ptz/wsdl">
              <tptz:ProfileToken>IPCProfilesToken0</tptz:ProfileToken>
              <tptz:PanTilt>true</tptz:PanTilt>
              <tptz:Zoom>true</tptz:Zoom>
            </tptz:Stop>
        """.trimIndent()
        sendSoap(ip, port, "/onvif/ptz_service", user, pass, body, callback)
    }

    fun setPreset(ip: String, port: Int, user: String, pass: String, presetToken: String, name: String, callback: (Boolean, String) -> Unit) {
        val body = """
            <tptz:SetPreset xmlns:tptz="http://www.onvif.org/ver20/ptz/wsdl">
              <tptz:ProfileToken>IPCProfilesToken0</tptz:ProfileToken>
              <tptz:PresetName>$name</tptz:PresetName>
              <tptz:PresetToken>$presetToken</tptz:PresetToken>
            </tptz:SetPreset>
        """.trimIndent()
        sendSoap(ip, port, "/onvif/ptz_service", user, pass, body, callback)
    }

    fun gotoPreset(ip: String, port: Int, user: String, pass: String, presetToken: String, callback: (Boolean, String) -> Unit) {
        val body = """
            <tptz:GotoPreset xmlns:tptz="http://www.onvif.org/ver20/ptz/wsdl">
              <tptz:ProfileToken>IPCProfilesToken0</tptz:ProfileToken>
              <tptz:PresetToken>$presetToken</tptz:PresetToken>
            </tptz:GotoPreset>
        """.trimIndent()
        sendSoap(ip, port, "/onvif/ptz_service", user, pass, body, callback)
    }

    fun sendAuxCommand(ip: String, port: Int, user: String, pass: String, command: String, callback: (Boolean, String) -> Unit) {
        val body = """
            <tptz:SendAuxiliaryCommand xmlns:tptz="http://www.onvif.org/ver20/ptz/wsdl">
              <tptz:ProfileToken>IPCProfilesToken0</tptz:ProfileToken>
              <tptz:AuxiliaryData>$command</tptz:AuxiliaryData>
            </tptz:SendAuxiliaryCommand>
        """.trimIndent()
        sendSoap(ip, port, "/onvif/ptz_service", user, pass, body, callback)
    }

    private fun sendSoap(
        ip: String,
        port: Int,
        path: String,
        user: String,
        pass: String,
        soapBody: String,
        callback: (Boolean, String) -> Unit
    ) {
        Thread {
            try {
                val nonce = ByteArray(16).also { SecureRandom().nextBytes(it) }
                val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
                sdf.timeZone = TimeZone.getTimeZone("UTC")
                val created = sdf.format(Date())

                val md = MessageDigest.getInstance("SHA-1")
                md.update(nonce)
                md.update(created.toByteArray(Charsets.UTF_8))
                md.update(pass.toByteArray(Charsets.UTF_8))
                val digest = Base64.encodeToString(md.digest(), Base64.NO_WRAP)
                val nonceB64 = Base64.encodeToString(nonce, Base64.NO_WRAP)

                val envelope = """
                    <?xml version="1.0" encoding="utf-8"?>
                    <s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope">
                      <s:Header>
                        <wsse:Security xmlns:wsse="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-secext-1.0.xsd">
                          <wsse:UsernameToken>
                            <wsse:Username>$user</wsse:Username>
                            <wsse:Password Type="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-username-token-profile-1.0#PasswordDigest">$digest</wsse:Password>
                            <wsse:Nonce EncodingType="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-soap-message-security-1.0#Base64Binary">$nonceB64</wsse:Nonce>
                            <wsu:Created xmlns:wsu="http://docs.oasis-open.org/wss/2004/01/oasis-200401-wss-wssecurity-utility-1.0.xsd">$created</wsu:Created>
                          </wsse:UsernameToken>
                        </wsse:Security>
                      </s:Header>
                      <s:Body>$soapBody</s:Body>
                    </s:Envelope>
                """.trimIndent()

                val url = URL("http://$ip:$port$path")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 2000
                    readTimeout = 2000
                    requestMethod = "POST"
                    doOutput = true
                    setRequestProperty("Content-Type", "application/soap+xml; charset=utf-8")
                }
                conn.outputStream.use { it.write(envelope.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                conn.disconnect()
                callback(code in 200..299, "HTTP $code")
            } catch (e: Exception) {
                callback(false, "Cổng ONVIF ($port) chưa mở trên camera này")
            }
        }.start()
    }
}
