import SwiftUI

/// 新内容出现时的淡入上浮。只动透明度和位移，不影响布局，不会干扰贴底滚动。
struct AppearUp: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let active: Bool
    @State private var shown = false

    func body(content: Content) -> some View {
        let hidden = active && !shown
        content
            .opacity(hidden ? 0 : 1)
            .offset(y: hidden && !reduceMotion ? 14 : 0)
            .onAppear {
                guard active else { shown = true; return }
                withAnimation(.smooth(duration: 0.35)) { shown = true }
            }
    }
}

/// 按下时轻微缩小，松手弹回。
struct PressableStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed && !reduceMotion ? 0.9 : 1)
            .opacity(configuration.isPressed ? 0.75 : 1)
            .animation(.snappy(duration: 0.18), value: configuration.isPressed)
    }
}
