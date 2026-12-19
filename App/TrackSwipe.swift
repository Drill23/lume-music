import SwiftUI
import UIKit

extension Track {
  var acceptsSwipe: Bool { sourceService != "Radio" && videoId?.hasPrefix("radio:") != true }
}

// Reject vertical movement before the recognizer can compete with ScrollView.
private struct SongPan: UIGestureRecognizerRepresentable {
  let change: (CGFloat, Bool) -> Void
  final class Coordinator: NSObject, UIGestureRecognizerDelegate {
    func gestureRecognizerShouldBegin(_ gesture: UIGestureRecognizer) -> Bool {
      guard let pan = gesture as? UIPanGestureRecognizer else { return false }
      let v = pan.velocity(in: nil)
      return abs(v.x) > abs(v.y) * 1.5 && pan.location(in:nil).x - pan.translation(in:nil).x > 22
    }
  }
  func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator { Coordinator() }
  func makeUIGestureRecognizer(context: Context) -> UIPanGestureRecognizer {
    let pan = UIPanGestureRecognizer()
    pan.maximumNumberOfTouches = 1
    pan.delegate = context.coordinator
    return pan
  }
  func handleUIGestureRecognizerAction(_ pan: UIPanGestureRecognizer, context: Context) {
    switch pan.state {
    case .changed, .began: change(pan.translation(in:nil).x,false)
    case .ended: change(pan.translation(in:nil).x,true)
    default: change(0,true)
    }
  }
}

private struct SongSwipe: ViewModifier {
  let track: Track
  @State private var x: CGFloat = 0
  @State private var pick: Track?
  func body(content: Content) -> some View {
    if track.acceptsSwipe {
      content.offset(x:x)
        .background(alignment: x >= 0 ? .leading : .trailing) {
          if abs(x)>1 {
            Image(systemName:x>0 ? "text.line.first.and.arrowtriangle.forward" : "text.badge.plus")
              .font(.system(size:21,weight:.bold)).foregroundStyle(.black)
              .frame(width:abs(x)).frame(maxHeight:.infinity)
              .background((x>0 ? Color.mint : Color.cyan).opacity(abs(x)>=64 ? 1 : 0.65))
              .clipShape(RoundedRectangle(cornerRadius:12))
          }
        }.clipped().contentShape(Rectangle())
        .gesture(SongPan { dx, finished in
          if !finished { x = min(110,max(-110,dx)); return }
          withAnimation(.snappy(duration:0.2)) { x=0 }
          if dx >= 64 { AudioPlayer.shared.playNextInQueue(track) }
          if dx <= -64 { Haptics.light(); pick=track }
        })
        .sheet(item:$pick) { AddToPlaylistSheet(track:$0) }
        .accessibilityAction(named: Text(L("Tocar a seguir"))) { AudioPlayer.shared.playNextInQueue(track) }
        .accessibilityAction(named: Text(L("Adicionar a uma playlist"))) { pick=track }
    } else { content }
  }
}
extension View {
  func trackSwipe(_ track: Track) -> some View { modifier(SongSwipe(track:track)) }
}
