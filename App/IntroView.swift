import SwiftUI

struct IntroView: View {
  let done: () -> Void
  @Environment(\.accessibilityReduceMotion) private var reduce
  @State private var start = false
  @State private var ended = false

  private func finish() {
    guard !ended else { return }
    ended = true
    done()
  }
  var body: some View {
    ZStack {
      Color.white.ignoresSafeArea()
      VStack(spacing: 14) {
        ZStack {
          if !reduce {
            ForEach(0..<3, id: \.self) { i in
              Circle().stroke(Color.black, lineWidth: 1)
                .scaleEffect(start ? 1.86 : 0.2)
                .opacity(start ? 0 : 0.3)
                .animation(.easeOut(duration: 0.8).delay(0.16 + Double(i)*0.08), value: start)
            }
          }
          Image("Note").resizable().scaledToFit()
            .mask(alignment: .bottom) { Rectangle().frame(height: start || reduce ? 138 : 0) }
            .rotationEffect(.degrees(start || reduce ? 0 : -17))
            .scaleEffect(start || reduce ? 1 : 0.8)
            .animation(reduce ? nil : .spring(response: 0.53, dampingFraction: 0.72), value: start)
        }.frame(width: 138, height: 138)
        Text("Lume Music").font(.system(size: 32, weight: .bold, design: .rounded))
          .tracking(-1).foregroundStyle(.black)
          .offset(y: start || reduce ? 0 : 14)
          .opacity(start || reduce ? 1 : 0)
          .animation(reduce ? nil : .easeOut(duration: 0.42).delay(0.42), value: start)
      }
    }.contentShape(Rectangle()).onTapGesture { finish() }
      .task {
        start = true
        try? await Task.sleep(for: .milliseconds(reduce ? 320 : 1180))
        if !Task.isCancelled { finish() }
      }
  }
}
