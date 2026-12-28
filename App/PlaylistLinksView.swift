import SwiftUI

struct PlaylistInvitation: Identifiable {
  let id=UUID()
  var raw:String=""
  var favorites=false
}

struct ReceivePlaylistSheet: View {
  var invitation:PlaylistInvitation
  @Environment(\.dismiss) private var dismiss
  @State private var raw=""
  @State private var preview:PlaylistCopy?
  @State private var waiting=false
  @State private var error=""
  @State private var profile:String?
  @State private var request:Task<Void,Never>?

  var body: some View {
    NavigationStack {
      ScrollView {
        VStack(alignment:.leading,spacing:18) {
          if let p=preview {
            Text(p.name).font(Theme.font(27,.bold)).lineLimit(3)
            Text(L("{0} músicas · Salvar uma cópia independente?",p.tracks.count))
              .font(Theme.font(15)).foregroundStyle(Theme.secondary)
            ForEach(Array(p.tracks.prefix(6).enumerated()),id:\.offset) { index, track in
              HStack(spacing:14) {
                Text(String(index+1)).foregroundStyle(Theme.secondary).monospacedDigit()
                VStack(alignment:.leading,spacing:3) {
                  Text(track.title).font(Theme.font(16,.semibold)).lineLimit(1)
                  Text(track.artist).font(Theme.font(14)).foregroundStyle(Theme.secondary).lineLimit(1)
                }
              }
            }
            if p.tracks.count>6 { Text(L("Mais {0} músicas",p.tracks.count-6)).foregroundStyle(Theme.secondary) }
            PrismButton(title:L("Importar"),systemImage:"plus") {
              guard profile==AccessService.shared.token,!AccessService.shared.needsCode else {
                preview=nil;error=L("A conta mudou. Abra o link novamente.");return
              }
              CloudLibrary.shared.addCopy(p,favorites:invitation.favorites)
              dismiss()
              AppModel.shared.showToast(L("Playlist salva na biblioteca."))
            }
          } else {
            TextField(L("Cole o link do Lume Music"),text:$raw,axis:.vertical)
              .lineLimit(1...4).textInputAutocapitalization(.never).autocorrectionDisabled()
              .keyboardType(.URL).padding().background(Theme.canvasRaised,in:RoundedRectangle(cornerRadius:16))
              .disabled(waiting)
            if waiting { ProgressView().frame(maxWidth:.infinity) }
            else { PrismButton(title:L("Ver playlist"),systemImage:"link",action:load) }
          }
          if !error.isEmpty { Text(error).font(Theme.font(15)).foregroundStyle(Theme.secondary) }
        }
        .foregroundStyle(Theme.text).padding(22)
      }
      .background(Theme.canvas).navigationTitle(L("Importar por link")).navigationBarTitleDisplayMode(.inline)
      .toolbar { ToolbarItem(placement:.cancellationAction) { Button(L("Fechar")) { dismiss() } } }
      .onAppear {
        if !invitation.raw.isEmpty && raw.isEmpty { raw=invitation.raw;load() }
      }
      .onDisappear {request?.cancel()}
    }
    .presentationDetents([.medium,.large])
  }
  private func load() {
    guard let key=PlaylistLinks.key(raw) else {error=L("Link expirado, cancelado ou inválido.");return}
    profile=AccessService.shared.token
    error="";waiting=true
    request=Task {
      defer {waiting=false}
      do { preview=try await CloudLibrary.shared.read(key) }
      catch is CancellationError {return}
      catch let issue as LibraryIssue {self.error=issue.message}
      catch {self.error=L("Não foi possível concluir. Tente novamente.")}
    }
  }
}

struct SharePlaylistSheet: View {
  let playlist: MusicPlaylist
  @ObservedObject private var access=AccessService.shared
  @State private var openingProfile:String?
  @Environment(\.dismiss) private var dismiss
  @State private var url:URL?
  @State private var waiting=false
  @State private var notice=""
  @State private var confirm=false
  @State private var count=0
  @State private var request:Task<Void,Never>?

  var body:some View {
    NavigationStack {
      ScrollView {
        VStack(spacing:16) {
          Text(playlist.name).font(Theme.font(24,.bold)).lineLimit(3)
          Text(L("Qualquer pessoa com o link poderá ver e copiar esta seleção por 30 dias. Alterações futuras ficam só com você."))
            .font(Theme.font(15)).foregroundStyle(Theme.secondary)
          Text(L("{0} músicas do catálogo. Arquivos locais ficam de fora.",count))
            .font(Theme.font(14)).foregroundStyle(Theme.secondary)
          if waiting { ProgressView() }
          else {
            if let url {
              ShareLink(item:url) {
                Label(L("Compartilhar"),systemImage:"square.and.arrow.up")
                  .font(Theme.font(16,.semibold)).foregroundStyle(Theme.onPrism)
                  .frame(maxWidth:.infinity,minHeight:50).background(Capsule().fill(Theme.prismDiagonal))
              }
              GlassButton(title:L("Copiar link"),systemImage:"doc.on.doc") {
                UIPasteboard.general.string=url.absoluteString;notice=L("Link copiado.")
              }
            } else if count>0 {
              PrismButton(title:L("Gerar link"),systemImage:"link") { perform(false) }
            }
            Button(L("Cancelar links da playlist"),role:.destructive) { confirm=true }.padding(.vertical,6)
          }
          if !notice.isEmpty { Text(notice).font(Theme.font(15)).foregroundStyle(Theme.secondary) }
        }.multilineTextAlignment(.center).padding(22)
      }
      .navigationTitle(L("Compartilhar playlist")).navigationBarTitleDisplayMode(.inline)
      .background(Theme.canvas)
      .toolbar {ToolbarItem(placement:.cancellationAction){Button(L("Fechar")){dismiss()}}}
      .confirmationDialog(L("Cancelar links da playlist?"),isPresented:$confirm,titleVisibility:.visible) {
        Button(L("Cancelar links"),role:.destructive) { perform(true) }
        Button(L("Voltar"),role:.cancel){}
      } message: { Text(L("Os links antigos vão parar de funcionar. Os amigos mantêm as cópias que já importaram.")) }
    }
    .presentationDetents([.medium,.large])
    .onChange(of:access.libraryProfile?.id) { _ in request?.cancel();dismiss() }
    .task {
      openingProfile=access.libraryProfile?.id
      let catalog=LibraryStore.shared.tracksById, ids=playlist.trackIds
      count=await Task.detached { ids.lazy.compactMap { catalog[$0] }.filter(\.canCloudSync).count }.value
    }
    .onDisappear { request?.cancel() }
  }
  private func perform(_ cancel:Bool) {
    guard let openingProfile,openingProfile==access.libraryProfile?.id else {dismiss();return}
    waiting=true;notice=""
    request=Task {
      defer {waiting=false}
      guard !Task.isCancelled,openingProfile==access.libraryProfile?.id else {return}
      do {
        if cancel {try await CloudLibrary.shared.revoke(playlist.id);url=nil;notice=L("Links cancelados.")}
        else {url=try await CloudLibrary.shared.publish(playlist)}
      } catch is CancellationError {return}
        catch let issue as LibraryIssue {notice=issue.message}
        catch {notice=L("Não foi possível concluir. Tente novamente.")}
    }
  }
}
