import SwiftUI

/// 等待回复时的小爪子：四个趾头依次弹起，掌垫跟着轻轻呼吸，像在踩奶。
struct PawThinking: View {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    var text = "思考中……"

    var body: some View {
        HStack(spacing: 10) {
            TimelineView(.animation(minimumInterval: 1 / 40, paused: reduceMotion)) { context in
                let t = context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 3600)
                Canvas { Self.draw(&$0, size: $1, time: reduceMotion ? nil : t) }
            }
            .frame(width: 30, height: 30)
            Text(text).font(.subheadline).foregroundStyle(.secondary).modifier(Shimmer(active: !reduceMotion))
        }
        .frame(minHeight: 32)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(text)
    }

    /// 一次踩踏的起落：0 → 1 → 0，其余时间静止。
    static func press(_ time: Double, delay: Double, period: Double = 1.5) -> Double {
        let p = (time - delay).truncatingRemainder(dividingBy: period) / 0.55
        let q = p < 0 ? p + period / 0.55 : p
        return q < 1 ? sin(q * .pi) : 0
    }

    private static func draw(_ c: inout GraphicsContext, size: CGSize, time: Double?) {
        let u = size.width / 30
        let sway = time.map { sin($0 * 2 * .pi / 3) * 5 } ?? 0
        c.translateBy(x: size.width / 2, y: size.height * 0.62)
        c.rotate(by: .degrees(sway))
        c.scaleBy(x: u, y: u)
        let tint = GraphicsContext.Shading.style(.tint)
        // 趾头：位置、大小、倾角。
        let toes: [(x: Double, y: Double, w: Double, h: Double, tilt: Double)] = [
            (-10.2, -3.6, 5.4, 7.2, -24), (-4.1, -10.4, 5.8, 8, -8), (4.1, -10.4, 5.8, 8, 8), (10.2, -3.6, 5.4, 7.2, 24),
        ]
        for (i, toe) in toes.enumerated() {
            let k = time.map { press($0, delay: Double(i) * 0.14) } ?? 0
            var d = c
            d.translateBy(x: toe.x * (1 + 0.08 * k), y: toe.y - 3 * k)
            d.rotate(by: .degrees(toe.tilt))
            let s = 1 + 0.14 * k
            d.scaleBy(x: s, y: s)
            d.opacity = time == nil ? 1 : 0.7 + 0.3 * k
            d.fill(Path(ellipseIn: CGRect(x: -toe.w / 2, y: -toe.h / 2, width: toe.w, height: toe.h)), with: tint)
        }
        let k = time.map { press($0, delay: 0.62) } ?? 0
        c.scaleBy(x: 1 + 0.07 * k, y: 1 - 0.05 * k)
        c.opacity = time == nil ? 1 : 0.85 + 0.15 * k
        var pad = Path()
        pad.move(to: .init(x: 0, y: -3.6))
        pad.addCurve(to: .init(x: 8, y: 6.2), control1: .init(x: 3.8, y: -3.6), control2: .init(x: 8, y: 2))
        pad.addCurve(to: .init(x: 0, y: 7.8), control1: .init(x: 8, y: 11), control2: .init(x: 3.4, y: 7.8))
        pad.addCurve(to: .init(x: -8, y: 6.2), control1: .init(x: -3.4, y: 7.8), control2: .init(x: -8, y: 11))
        pad.addCurve(to: .init(x: 0, y: -3.6), control1: .init(x: -8, y: 2), control2: .init(x: -3.8, y: -3.6))
        c.fill(pad, with: tint)
    }
}

/// 文字上缓慢扫过的一道亮光。
private struct Shimmer: ViewModifier {
    let active: Bool
    func body(content: Content) -> some View {
        if active {
            TimelineView(.animation(minimumInterval: 1 / 30)) { context in
                let x = context.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 1.8) / 1.8 * 2 - 0.5
                content.mask {
                    LinearGradient(stops: [.init(color: .black.opacity(0.6), location: 0), .init(color: .black, location: 0.5), .init(color: .black.opacity(0.6), location: 1)],
                                   startPoint: .init(x: x - 0.4, y: 0.5), endPoint: .init(x: x + 0.4, y: 0.5))
                }
            }
        } else { content }
    }
}
