// SPDX-License-Identifier: GPL-3.0-only
package io.github.mulsae.leafcall

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.view.WindowManager
import android.widget.Toast
import org.json.JSONException
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean

internal class SettingsTransfer(private val activity: Activity, private val onRestore: () -> Unit) {
    private val context = activity.applicationContext
    private var operation: AtomicBoolean? = null
    private var audioOperation = false

    fun show() {
        val options = arrayOf("파일로 보내기", "파일에서 받기", "소리로 보내기", "소리로 받기")
        AlertDialog.Builder(activity).setTitle("설정 옮기기").setIcon(R.drawable.lucide_archive)
            .setItems(options) { _, index ->
                when (index) {
                    0 -> selectFile(export = true)
                    1 -> selectFile(export = false)
                    2 -> confirmSend()
                    3 -> requestMicrophone(send = false)
                }
            }.setNegativeButton("닫기", null).show()
    }

    @Suppress("DEPRECATION") // Android 10 framework document picker.
    private fun selectFile(export: Boolean) {
        val filename = "bot-dial-settings.json"
        val intent = Intent(if (export) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
        if (export) intent.putExtra(Intent.EXTRA_TITLE, filename)
        try {
            activity.startActivityForResult(intent, if (export) EXPORT else IMPORT)
        } catch (_: ActivityNotFoundException) {
            toast("설정 파일을 고를 수 있는 앱이 없어요.")
        }
    }

    fun handleActivityResult(request: Int, result: Int, intent: Intent?): Boolean {
        if (request != EXPORT && request != IMPORT) return false
        val uri = intent?.data
        if (result != Activity.RESULT_OK || uri?.scheme != "content") return true
        if (request == EXPORT) {
            run("설정 파일 저장 중", onSuccess = { toast("설정 파일을 저장했어요.") }) { _, _ ->
                BotBackup(context).export(uri)
            }
        } else {
            run("설정 파일 읽는 중", onSuccess = ::confirmRestore) { _, _ -> BotBackup(context).read(uri) }
        }
        return true
    }

    private fun confirmSend() {
        AlertDialog.Builder(activity).setTitle("소리로 설정 보내기")
            .setMessage("받는 기기에서 먼저 소리로 받기를 누르세요. 두 기기를 가까이 두면 스피커와 마이크로 응답을 주고받아 설정을 옮깁니다.")
            .setNegativeButton("취소", null)
            .setPositiveButton("보내기") { _, _ -> requestMicrophone(send = true) }.show()
    }

    private fun requestMicrophone(send: Boolean) {
        if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            if (send) send() else receive()
        } else {
            activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), if (send) SEND_MIC else RECEIVE_MIC)
        }
    }

    fun handlePermissionResult(request: Int, results: IntArray): Boolean {
        if (request != SEND_MIC && request != RECEIVE_MIC) return false
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            if (request == SEND_MIC) send() else receive()
        } else {
            toast("두 기기가 소리로 응답하려면 마이크 접근을 허용해 주세요.")
        }
        return true
    }

    private fun send() {
        run("받는 기기의 응답 기다리는 중", audio = true, onSuccess = { toast("받는 기기에서 설정 전체를 확인했어요.") }) { canceled, status ->
            val data = BotBackup(context).forSound()
            if (data.size > SettingsAudioProtocol.MAX_PAYLOAD) {
                throw SettingsAudioProtocol.Failure("설정이 소리 전송 한도를 넘었어요. 파일로 보내기를 사용해 주세요.")
            }
            SettingsAudio(context, canceled).use { audio ->
                audio.prepare()
                SettingsAudioProtocol.send(audio, data, canceled) { sent, total ->
                    status(if (sent == total) "받는 기기의 전체 검증을 기다리고 있어요." else "설정 보내는 중 · $sent / $total")
                }
            }
        }
    }

    private fun receive() {
        run("소리로 설정 받기", audio = true, onSuccess = ::confirmRestore) { canceled, status ->
            val data = SettingsAudio(
                context, canceled,
                onListening = { status("수신 준비됨. 이 화면을 열어 둔 채 원본 기기에서 보내기를 누르세요.") },
                onSignal = { status("전송 신호 감지 · 연결 확인 중") },
            ).use { audio ->
                audio.prepare()
                SettingsAudioProtocol.receive(audio, canceled) { received, total ->
                    status(if (received == total) "받은 설정 전체를 검증하고 있어요." else "설정 받는 중 · $received / $total")
                }
            }
            BotBackup(context).fromSound(data)
        }
    }

    private fun confirmRestore(settings: BotBackup.Settings) {
        AlertDialog.Builder(activity).setTitle("받은 설정 적용")
            .setMessage("받은 파일 또는 소리에 봇 ${settings.bots.size}개와 통화 버튼 설정이 들어 있어요. " +
                "새 봇을 목록에 추가하고 통화 버튼과 복귀 설정을 적용합니다. 기존 봇과 사진은 유지됩니다.")
            .setNegativeButton("취소", null)
            .setPositiveButton("적용") { _, _ ->
                run("받은 설정 적용 중", onSuccess = { count ->
                    toast("설정을 적용하고 새 봇 ${count}개를 추가했어요.")
                    onRestore()
                }) { _, _ -> BotBackup(context).restore(settings) }
            }.show()
    }

    fun pause() {
        if (audioOperation) operation?.set(true)
    }

    private fun <T> run(
        title: String, audio: Boolean = false, onSuccess: (T) -> Unit,
        block: (AtomicBoolean, (String) -> Unit) -> T,
    ) {
        if (operation != null) {
            toast("설정을 옮기는 중이에요.")
            return
        }
        val canceled = AtomicBoolean()
        operation = canceled
        audioOperation = audio
        val content = AlertDialog.Builder(activity).setTitle(title).setCancelable(false)
        if (audio) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            content.setMessage("두 기기를 가까이 두세요. 배경 소음이 적을수록 잘 전달돼요.")
            content.setNegativeButton("취소") { _, _ -> canceled.set(true) }
        }
        val dialog = content.show()
        Thread {
            val result = try {
                Result.success(block(canceled) { message ->
                    activity.runOnUiThread {
                        if (!canceled.get() && dialog.isShowing) dialog.setMessage(message)
                    }
                })
            } catch (failure: IOException) {
                Result.failure(failure)
            } catch (failure: JSONException) {
                Result.failure(failure)
            } catch (failure: IllegalArgumentException) {
                Result.failure(failure)
            } catch (failure: IllegalStateException) {
                Result.failure(failure)
            } catch (failure: SecurityException) {
                Result.failure(failure)
            }
            activity.runOnUiThread {
                operation = null
                audioOperation = false
                if (!activity.isDestroyed) {
                    if (audio) activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    dialog.dismiss()
                    if (!canceled.get()) result.fold(onSuccess) { failure ->
                        toast((failure as? SettingsAudioProtocol.Failure)?.message
                            ?: "설정을 옮기지 못했어요. 파일 또는 오디오 연결을 확인해 주세요.")
                    }
                }
            }
        }.start()
    }

    private fun toast(text: String) = Toast.makeText(context, text, Toast.LENGTH_LONG).show()

    companion object {
        private const val EXPORT = 111
        private const val IMPORT = 112
        private const val RECEIVE_MIC = 113
        private const val SEND_MIC = 114
    }
}
