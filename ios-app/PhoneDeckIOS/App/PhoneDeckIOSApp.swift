import SwiftUI

@main
struct PhoneDeckIOSApp: App {
    @State private var client = DeckTransportClient()

    var body: some Scene {
        WindowGroup {
            RootDeckContainer(client: client)
                .preferredColorScheme(.dark)
                .onOpenURL { url in
                    _ = client.connectFromPairingURI(url.absoluteString)
                }
                .task {
                    #if DEBUG
                    if let uri = ProcessInfo.processInfo.environment["PHONEDECK_PAIR_URI"], !uri.isEmpty {
                        _ = client.connectFromPairingURI(uri)
                    }
                    #endif
                }
        }
    }
}

struct RootDeckContainer: View {
    let client: DeckTransportClient

    var body: some View {
        ZStack {
            if client.showLauncher {
                ConnectionLauncherView(client: client)
            } else if client.workspace == .screen {
                RemoteScreenView(client: client)
            } else {
                ControlDeckView(client: client)
            }

            if let toast = client.toastMessage {
                VStack {
                    Spacer()
                    Text(toast)
                        .font(DeckFont.mono(12, weight: .medium))
                        .foregroundStyle(DeckPalette.inkPrimary)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 9)
                        .background(DeckPalette.surfaceRaised)
                        .clipShape(RoundedRectangle(cornerRadius: 12))
                        .overlay(
                            RoundedRectangle(cornerRadius: 12)
                                .stroke(DeckPalette.hairlineStrong, lineWidth: 1)
                        )
                        .padding(.bottom, 28)
                }
                .transition(.move(edge: .bottom).combined(with: .opacity))
                .allowsHitTesting(false)
            }
        }
        .animation(.easeOut(duration: 0.2), value: client.toastMessage)
        .animation(.easeOut(duration: 0.22), value: client.showLauncher)
        .animation(.easeOut(duration: 0.22), value: client.workspace)
    }
}
