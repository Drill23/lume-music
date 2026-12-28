package com.adriano.lumemusic

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import com.adriano.lumemusic.ui.keyboardDismissing
import com.adriano.lumemusic.ui.screens.UpgradeSheet
import com.adriano.lumemusic.ui.screens.RestoreDialog
import com.adriano.lumemusic.ui.screens.EmailRecoveryButton
import com.adriano.lumemusic.ui.theme.LumeTheme
import com.adriano.lumemusic.access.*
import kotlinx.serialization.json.*
import java.io.File
import com.adriano.lumemusic.ui.UpgradeModel

// Isolated emulator fixture. No access to the network or to a customer's account.
class PixRegressionActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Match the reported PT-BR screen even on an English emulator.
        getSharedPreferences("lume_prefs",0).edit().putString("lume.language","pt-BR").apply()
        com.adriano.lumemusic.i18n.Lang.init(applicationContext)
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val proof=File(cacheDir,"pix-qa.txt")
        proof.writeText("empty")
        val store=object:SecureStore {
            val items=mutableMapOf("lume.access.config" to """{"apiBase":"https://example.invalid","required":false}""")
            override fun get(key:String)=items[key]
            override fun put(key:String,value:String?) { if(value==null) items.remove(key) else items[key]=value }
        }
        val http=object:AccessHttp {
            var count=0
            override suspend fun get(url:String,timeoutMs:Long)=HttpResult(404,"{}")
            override suspend fun post(url:String,json:String,bearer:String?,timeoutMs:Long):HttpResult {
                if(url!="https://example.invalid/api/purchase/create")return HttpResult(404,"{}")
                val data=Json.parseToJsonElement(json).jsonObject
                count++
                if(count!=1 || data["method"]?.jsonPrimitive?.content!="pix" ||
                    data["email"]?.jsonPrimitive?.content!="comprador@example.com") {
                    proof.writeText("unexpected-request")
                    return HttpResult(400,"{}")
                }
                proof.writeText("single-normalized-pix")
                return HttpResult(200,"""{"ok":true,"method":"pix","orderId":"LM-TESTE1","amount":1000,"amountText":"R$ 10,00","status":"pending","pix":{"name":"Teste","copiaECola":"TESTE-SEM-VALOR-SEM-PAGAMENTO","automatic":false}}""")
            }
        }
        val svc=PurchaseService(http,store,AccessService(store,http))
        Purchase::class.java.getDeclaredField("service").apply { isAccessible=true }.set(Purchase,svc)
        UpgradeModel.buyerEmail = ""
        val config = PurchaseConfigResult("R$ 10,00", stripeMethod = PaymentMethodOption(true,500,"US$ 5.00","USD"))
        UpgradeModel::class.java.getDeclaredMethod("applyConfig",PurchaseConfigResult::class.java)
            .apply { isAccessible = true }.invoke(UpgradeModel,config)
        // Set the presentation flag only. Calling openUpgrade would enqueue a separate config request.
        @Suppress("UNCHECKED_CAST")
        val presenting=UpgradeModel::class.java.getDeclaredField("showUpgrade\$delegate")
            .apply { isAccessible = true }.get(UpgradeModel) as androidx.compose.runtime.MutableState<Boolean>
        presenting.value=true
        val form=intent.getStringExtra("case")
        setContent { LumeTheme {
            Box(Modifier.fillMaxSize().keyboardDismissing(),contentAlignment = androidx.compose.ui.Alignment.Center) {
                when(form) {
                    "restore" -> RestoreDialog()
                    "recovery" -> EmailRecoveryButton()
                    else -> if (UpgradeModel.showUpgrade) UpgradeSheet()
                }
            }
        } }
    }
}
