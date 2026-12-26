import SwiftUI

struct RootView: View {
    @Environment(AppModel.self) private var app

    var body: some View {
        ZStack {
            switch app.phase {
            case .launching:
                ProgressView("正在连接…").controlSize(.large)
            case .loggedOut:
                LoginView()
            case .offline(let reason):
                ContentUnavailableView {
                    Label("连接不上服务器", systemImage: "wifi.exclamationmark")
                } description: {
                    Text(reason)
                } actions: {
                    Button("重试") { Task { await app.start() } }.buttonStyle(.glassProminent)
                    Button("更换服务器") { app.changeServer() }.buttonStyle(.glass)
                }
            case .loggedIn:
                if let workspace = app.workspace {
                    MainView().environment(workspace)
                }
            }
        }
        .animation(.smooth(duration: 0.3), value: app.phase)
        .task { await app.start() }
    }
}
