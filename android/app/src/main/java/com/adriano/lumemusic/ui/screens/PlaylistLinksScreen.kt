package com.adriano.lumemusic.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalInputModeManager
import com.adriano.lumemusic.ui.theme.LocalDark
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.adriano.lumemusic.access.Access
import com.adriano.lumemusic.access.AccessState
import com.adriano.lumemusic.data.LibraryStore
import com.adriano.lumemusic.i18n.L
import com.adriano.lumemusic.link.*
import com.adriano.lumemusic.ui.AppModel
import com.adriano.lumemusic.ui.GlassButton
import com.adriano.lumemusic.ui.LumeRoute
import com.adriano.lumemusic.ui.PrismButton
import com.adriano.lumemusic.ui.QrMatrix
import com.adriano.lumemusic.ui.theme.Theme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal object PlaylistDialogs {
    sealed interface Page {
        data class Manage(val id:String):Page
        data class Revoke(val id:String):Page
        data class Preview(val key:String,val favorites:Boolean):Page
        data class Link(val value:String):Page
        data class Done(val message:String):Page
        data object Input:Page
    }
    var page by mutableStateOf<Page?>(null)
        private set
    fun open(raw:String, favorites:Boolean=false):Boolean {
        val key=PlaylistLinks.keyOf(raw)
        if(key!=null) page=Page.Preview(key,favorites)
        else if(raw.contains("lumemusic://playlist",true) || raw.contains("lume-music-painel.adriano-s-almeida.chatgpt.site/p/",true))
            page=Page.Done(L("Link expirado, cancelado ou inválido."))
        else return false
        return true
    }
    fun share(id:String){ page=Page.Manage(id) }
    fun paste(){ page=Page.Input }
    @Composable fun Host(tv:Boolean) {
        if(page==null)return
        if(tv) {
            // Dialog lives above TvRootScreen. Use the same palette for controls and background.
            val dark=resolveTvDark(AppModel.tvAppearance,isSystemInDarkTheme())
            CompositionLocalProvider(LocalDark provides dark,LocalTvPalette provides if(dark)TvPalette.Dark else TvPalette.Light) {
                contents(true)
            }
        } else contents(false)
    }
    @Composable private fun contents(tv:Boolean) {
        val current=page ?: return
        val ctx=LocalContext.current
        val gate by Access.service.state.collectAsState()
        if(tv) {
            var allowed by remember(current){mutableStateOf(LumeLink.tvAccessValid(ctx))}
            LaunchedEffect(current) {
                while(!allowed){delay(1000);allowed=LumeLink.tvAccessValid(ctx)}
            }
            if(!allowed)return
        } else if(gate !is AccessState.Active && gate !is AccessState.Open)return
        key(current) {
            val scope=rememberCoroutineScope()
            var loading by remember { mutableStateOf(false) }
            var warning by remember { mutableStateOf("") }
            var preview by remember { mutableStateOf<SharedPlaylist?>(null) }
            var input by remember { mutableStateOf("") }
            val profile=remember { LumeLink.libraryIdentity(ctx)?.token }
            fun close(){page=null}
            fun request(block:suspend ()->Unit) {
                if(loading)return
                warning=""; loading=true
                scope.launch {
                    try { block() }
                    catch(e:CancellationException){throw e}
                    catch(e:Exception){warning=(e as? LibraryIssue)?.text ?: L("Não foi possível concluir. Tente novamente.")}
                    finally{loading=false}
                }
            }
            LaunchedEffect(current) {
                if(current is Page.Preview) request { preview=CloudLibrary.read(current.key) }
            }
            Dialog(onDismissRequest={close()},properties=DialogProperties(usePlatformDefaultWidth=false)) {
                Column(Modifier.systemBarsPadding().imePadding().padding(18.dp).widthIn(max=if(tv)540.dp else 430.dp)
                    .fillMaxWidth().background(Theme.canvasRaised,RoundedCornerShape(26.dp))
                    .verticalScroll(rememberScrollState()).padding(22.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    @Composable fun title(text:String) {
                        Text(text,style=Theme.font(23f,FontWeight.Bold,Theme.text),maxLines=2,overflow=TextOverflow.Ellipsis)
                    }
                    @Composable fun detail(text:String) {
                        Text(text,style=Theme.font(if(tv)17f else 15f,color=Theme.secondary),maxLines=5,overflow=TextOverflow.Ellipsis)
                    }
                    @Composable fun action(text:String,primary:Boolean=false,icon:String?=null,run:()->Unit) {
                        if(tv) {
                            val first=remember { FocusRequester() }
                            val window=LocalWindowInfo.current
                            val inputMode=LocalInputModeManager.current
                            LaunchedEffect(window.isWindowFocused,primary,text) {
                                if(primary && window.isWindowFocused) {
                                    inputMode.requestInputMode(InputMode.Keyboard)
                                    withFrameNanos { }
                                    first.requestFocus()
                                }
                            }
                            TvButton(text,Modifier.fillMaxWidth(),icon=icon,primary=primary,
                                focusRequester=if(primary) first else null,onClick=run)
                        } else if(primary) PrismButton(text,icon,onClick=run)
                        else GlassButton(text,icon,onClick=run)
                    }
                    when(current) {
                        is Page.Manage -> {
                            val p=LibraryStore.playlists.firstOrNull {it.id==current.id}
                            title(p?.name ?: L("Playlist não encontrada"))
                            if(p!=null) {
                                val count=remember(p,LibraryStore.tracksById) { LibraryStore.tracks(p).count {it.canSync()} }
                                detail(L("Qualquer pessoa com o link poderá ver e copiar esta seleção por 30 dias. Alterações futuras ficam só com você."))
                                detail(L("{0} músicas do catálogo. Arquivos locais ficam de fora.",count))
                                if(!loading) {
                                    if(count>0)action(L("Gerar link"),true,"link") { request {
                                        val link=CloudLibrary.publish(ctx,p)
                                        if(page==current) page=Page.Link(link)
                                    } }
                                    action(L("Cancelar links da playlist"),count==0) { page=Page.Revoke(p.id) }
                                }
                            }
                        }
                        is Page.Revoke -> {
                            title(L("Cancelar links da playlist?"))
                            detail(L("Os links antigos vão parar de funcionar. Os amigos mantêm as cópias que já importaram."))
                            if(!loading)action(L("Cancelar links"),true) { request {
                                CloudLibrary.revoke(ctx,current.id)
                                if(page==current)page=Page.Done(L("Links cancelados."))
                            } }
                        }
                        is Page.Input -> {
                            title(L("Importar por link"))
                            OutlinedTextField(input,{input=it.take(500);warning=""},singleLine=true,
                                modifier=Modifier.fillMaxWidth(),textStyle=Theme.font(16f,color=Theme.text),
                                colors=OutlinedTextFieldDefaults.colors(focusedBorderColor=Theme.rose,cursorColor=Theme.rose),
                                placeholder={detail(L("Cole o link do Lume Music"))})
                            action(L("Ver playlist"),true,"link"){
                                if(!open(input)) warning=L("Cole o link do Lume Music")
                            }
                        }
                        is Page.Preview -> {
                            val p=preview
                            if(p==null) {
                                title(L("Playlist compartilhada"))
                                if(!loading && warning.isNotBlank()) action(L("Tentar novamente"),true){ request {preview=CloudLibrary.read(current.key)} }
                            } else {
                                title(p.name)
                                detail(L("{0} músicas · Salvar uma cópia independente?",p.tracks.size))
                                p.tracks.take(4).forEach { t->Text(t.title+" · "+t.artist,style=Theme.font(15f,color=Theme.text),maxLines=1,overflow=TextOverflow.Ellipsis) }
                                if(p.tracks.size>4) detail(L("Mais {0} músicas",p.tracks.size-4))
                                action(L("Importar"),true,"plus"){
                                    if(profile!=LumeLink.libraryIdentity(ctx)?.token || (tv && !LumeLink.tvAccessValid(ctx))) {
                                        page=Page.Done(L("A conta mudou. Abra o link novamente."))
                                    } else {
                                        val list=CloudLibrary.importCopy(p,current.favorites)
                                        if(tv)page=Page.Done(L("Playlist salva na biblioteca."))
                                        else {close();AppModel.push(LumeRoute.Playlist(list.id));AppModel.showToast(L("Playlist salva na biblioteca."))}
                                    }
                                }
                            }
                        }
                        is Page.Link -> {
                            title(L("Seu link está pronto"))
                            if(tv) {
                                detail(L("Leia o QR com a câmera do celular para abrir ou compartilhar a playlist."))
                                val matrix=remember(current.value){QrMatrix.build(current.value)}
                                if(matrix!=null)Canvas(Modifier.align(Alignment.CenterHorizontally).size(196.dp).background(Color.White)) {
                                    val n=matrix.size
                                    val cell=(size.minDimension.toInt()/(n+8)).toFloat()
                                    val start=((size.width-n*cell)/2).toInt()
                                    for(y in 0 until n) for(x in 0 until n) if(matrix[y][x])
                                        drawRect(Color.Black,Offset(start+x*cell,start+y*cell),Size(cell,cell))
                                }
                            } else action(L("Compartilhar"),true,"square.and.arrow.up"){
                                val intent=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,current.value)
                                runCatching {ctx.startActivity(Intent.createChooser(intent,L("Compartilhar playlist")))}
                                    .onFailure { warning=L("Copie o link para compartilhar.") }
                            }
                            action(L("Copiar link"),tv,"link"){
                                val clipboard=ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("Lume Music",current.value))
                                warning=L("Link copiado.")
                            }
                        }
                        is Page.Done -> title(current.message)
                    }
                    if(loading)detail(L("Carregando…"))
                    if(warning.isNotBlank())detail(warning)
                    action(if(current is Page.Revoke)L("Voltar") else L("Fechar"),current is Page.Done || loading){close()}
                }
            }
        }
    }
}
