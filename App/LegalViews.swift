import SwiftUI

// MARK: - Texto completo dos Termos (rolável, títulos das seções em negrito)

struct TermsDocumentView: View {
  var body: some View {
    ScrollView {
      VStack(alignment: .leading, spacing: 18) {
        VStack(alignment: .leading, spacing: 4) {
          Text(L(LegalText.documentTitle))
            .font(Theme.font(22, .bold))
            .foregroundStyle(Theme.text)
          Text(L("Última atualização: {0}", L(LegalText.updated)))
            .font(Theme.font(13))
            .foregroundStyle(Theme.secondary)
        }
        ForEach(LegalText.sections) { sec in
          VStack(alignment: .leading, spacing: 8) {
            Text(L(sec.title))
              .font(Theme.font(17, .bold))
              .foregroundStyle(Theme.text)
              .fixedSize(horizontal: false, vertical: true)
            ForEach(Array(sec.blocks.enumerated()), id: \.offset) { _, block in
              switch block {
              case .paragraph(let t):
                Text(L(t))
                  .font(Theme.font(15))
                  .foregroundStyle(Theme.text.opacity(0.9))
                  .fixedSize(horizontal: false, vertical: true)
              case .bullet(let t):
                HStack(alignment: .firstTextBaseline, spacing: 8) {
                  Text("•").font(Theme.font(15, .bold)).foregroundStyle(Theme.secondary)
                  Text(L(t))
                    .font(Theme.font(15))
                    .foregroundStyle(Theme.text.opacity(0.9))
                    .fixedSize(horizontal: false, vertical: true)
                }
                .padding(.leading, 4)
              }
            }
          }
        }
        Text(L(LegalText.closing))
          .font(Theme.font(15, .semibold))
          .foregroundStyle(Theme.text)
          .fixedSize(horizontal: false, vertical: true)
          .padding(.top, 4)
      }
      .padding(.horizontal, 20)
      .padding(.vertical, 20)
      .frame(maxWidth: .infinity, alignment: .leading)
    }
  }
}

/// Tela dos Ajustes (empilhada na navegação, com o cabeçalho padrão do app).
struct TermsOfUseScreen: View {
  var body: some View {
    TermsDocumentView()
      .lumeTabScroll()
      .background(Theme.canvas.ignoresSafeArea())
      .lumeDetailChrome(title: L("Termos de Uso"), alwaysShowTitle: true)
  }
}

/// Mesma tela apresentada em folha (a partir do pop-up de primeira abertura).
struct TermsSheet: View {
  @Environment(\.dismiss) private var dismiss
  var body: some View {
    NavigationStack {
      TermsDocumentView()
        .background(Theme.canvas.ignoresSafeArea())
        .navigationTitle(L("Termos de Uso"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
          ToolbarItem(placement: .topBarTrailing) {
            Button(L("Fechar")) { dismiss() }
          }
        }
    }
  }
}

// MARK: - Pop-up da primeira abertura

struct LegalNoticeCard: View {
  @ObservedObject private var popups = Popups.shared
  @State private var showTerms = false

  var body: some View {
    GlassPopup {
      ZStack {
        Circle().fill(Color.clear).frame(width: 72, height: 72).glassCircle(tint: Theme.lavender.opacity(0.35))
        Image(systemName: "checkmark.shield")
          .font(.system(size: 30, weight: .semibold))
          .foregroundStyle(Theme.prismDiagonal)
      }
      Text(L(LegalText.noticeTitle))
        .font(.system(size: 23, weight: .bold, design: .rounded))
        .foregroundStyle(Theme.text)
        .multilineTextAlignment(.center)
      VStack(spacing: 10) {
        ForEach(Array(LegalText.noticeParagraphs.enumerated()), id: \.offset) { _, p in
          Text(L(p))
            .font(Theme.font(14.5))
            .foregroundStyle(Theme.text.opacity(0.92))
            .multilineTextAlignment(.leading)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
      }
      VStack(spacing: 8) {
        PrismButton(title: L(LegalText.acceptLabel), systemImage: "checkmark", height: 50) {
          UserDefaults.standard.set(true, forKey: LegalText.acceptedKey)
          popups.dismiss()
        }
        Button {
          Haptics.light()
          showTerms = true
        } label: {
          Text(L(LegalText.fullLinkLabel))
            .font(Theme.font(14, .medium))
            .foregroundStyle(Theme.accent)
            .frame(maxWidth: .infinity, minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
      }
    }
    .sheet(isPresented: $showTerms) { TermsSheet() }
  }
}
