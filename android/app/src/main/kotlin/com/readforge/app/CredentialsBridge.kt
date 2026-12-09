package com.readforge.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodChannel
import java.security.KeyStore
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class CredentialsBridge(context: Context, messenger: BinaryMessenger) {
    private val prefs=context.applicationContext.getSharedPreferences("readforge-vault",Context.MODE_PRIVATE)
    private val channel=MethodChannel(messenger,"readforge/credentials")
    private val worker=Executors.newSingleThreadExecutor()
    private val main=android.os.Handler(android.os.Looper.getMainLooper())
    init {
        channel.setMethodCallHandler { call, reply ->
            val provider=call.argument<String>("provider")
            if(provider !in setOf("gemini","elevenlabs")) {
                reply.error("provider","Unsupported provider.",null);return@setMethodCallHandler
            }
            val name=provider!!
            if(call.method !in setOf("get","set","clear","has")) {
                reply.notImplemented();return@setMethodCallHandler
            }
            worker.execute {
                try {
                    val output: Any?=when(call.method) {
                        "get" -> prefs.getString(name,null)?.let { decode(name,it) }
                        "has" -> prefs.contains(name)
                        "set" -> {
                            val value=call.argument<String>("value")?.trim().orEmpty()
                            if(value.length !in 12..512 || value.any { it.isWhitespace() || it.isISOControl() }) {
                                main.post { reply.error("key-format","Enter a valid provider key without spaces.",null) }
                                return@execute
                            }
                            check(prefs.edit().putString(name,encode(name,value)).commit())
                            true
                        }
                        else -> { check(prefs.edit().remove(name).commit()); true }
                    }
                    main.post { reply.success(output) }
                } catch(e:Exception) {
                    main.post { reply.error("vault","Credential storage could not complete the request. Clear the saved key and try again.",null) }
                }
            }
        }
    }
    private fun key(): SecretKey {
        val vault=KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (vault.getKey(ALIAS,null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    private fun encode(provider:String,value:String):String {
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        cipher.updateAAD(provider.toByteArray(Charsets.UTF_8))
        val iv=cipher.iv
        check(iv.size==12)
        return Base64.encodeToString(iv+cipher.doFinal(value.toByteArray(Charsets.UTF_8)),Base64.NO_WRAP)
    }
    private fun decode(provider:String,stored:String):String {
        val data=Base64.decode(stored,Base64.NO_WRAP)
        check(data.size in 29..4096)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,data.copyOfRange(0,12)))
        cipher.updateAAD(provider.toByteArray(Charsets.UTF_8))
        return cipher.doFinal(data,12,data.size-12).toString(Charsets.UTF_8)
    }
    fun dispose() { channel.setMethodCallHandler(null);worker.shutdown() }
    companion object { private const val ALIAS="readforge.credentials.v1" }
}
