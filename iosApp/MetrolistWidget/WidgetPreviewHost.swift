import Shared
import SwiftUI
import UIKit
import WidgetKit

/// Draws the widget views inside the app for the widget settings.
@available(iOS 17.0, *)
final class WidgetPreviewHost: NSObject, IosWidgetPreviewProvider {
    func createPreview() -> UIView {
        WidgetPreviewView()
    }

    func updatePreview(view: UIView, kind: String, size: String, layouts: String, dark: Bool) {
        guard let view = view as? WidgetPreviewView,
              let layouts = try? JSONDecoder().decode(WidgetLayouts.self, from: Data(layouts.utf8))
        else { return }
        let family: WidgetFamily = switch size {
        case "medium": .systemMedium
        case "large": .systemLarge
        default: .systemSmall
        }
        view.show(WidgetPreview(kind: kind, family: family, layouts: layouts, dark: dark))
    }
}

@available(iOS 17.0, *)
private final class WidgetPreviewView: UIView {
    private let host = UIHostingController<WidgetPreview?>(rootView: nil)

    init() {
        super.init(frame: .zero)
        backgroundColor = .clear
        isUserInteractionEnabled = false
        host.view.backgroundColor = .clear
        host.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        host.safeAreaRegions = []
        addSubview(host.view)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { nil }

    func show(_ preview: WidgetPreview) {
        host.rootView = preview
    }
}

@available(iOS 17.0, *)
private struct WidgetPreview: View {
    let kind: String
    let family: WidgetFamily
    let layouts: WidgetLayouts
    let dark: Bool

    // Matches WidgetFamilySize in shared/src/iosMain.
    private var size: CGSize {
        switch family {
        case .systemMedium: CGSize(width: 338, height: 158)
        case .systemLarge: CGSize(width: 338, height: 354)
        default: CGSize(width: 158, height: 158)
        }
    }

    var body: some View {
        let stored = NowPlayingSnapshot.load()
        let snapshot = stored?.hasSong == true ? stored : NowPlayingSnapshot.sample(palette: stored?.palette)
        let scheme: ColorScheme = dark ? .dark : .light
        let theme = snapshot?.palette?.theme(scheme) ?? .system
        GeometryReader { proxy in
            widget(snapshot)
                // WidgetKit adds these margins and the background on the home screen.
                .padding(16)
                .frame(width: size.width, height: size.height)
                .background(kind == "MINI_PLAYER" ? theme.primaryContainer : theme.surface)
                .clipShape(RoundedRectangle(cornerRadius: 22, style: .continuous))
                .scaleEffect(min(1, proxy.size.width / size.width, proxy.size.height / size.height))
                .position(x: proxy.size.width / 2, y: proxy.size.height / 2)
        }
        .environment(\.colorScheme, scheme)
    }

    @ViewBuilder private func widget(_ snapshot: NowPlayingSnapshot?) -> some View {
        let labels = WidgetLabels.load()
        let entry = NowPlayingEntry(snapshot: snapshot, labels: labels, layouts: layouts)
        switch kind {
        case "MINI_PLAYER":
            MiniPlayerWidgetView(entry: entry, family: family, isPreview: true)
        case "EXPRESSIVE":
            ExpressivePlayerWidgetView(entry: entry, family: family)
        case "TURNTABLE":
            TurntableWidgetView(entry: entry, family: family)
        case "PLAYLISTS":
            PlaylistsWidgetView(entry: PlaylistsEntry(nowPlaying: snapshot, playlists: .load(), labels: labels, layouts: layouts), family: family)
        default:
            MusicPlayerWidgetView(entry: entry, family: family)
        }
    }
}

@available(iOS 17.0, *)
private extension NowPlayingSnapshot {
    /// Stands in while nothing plays, so every button and detail can be seen.
    static func sample(palette: WidgetPalette?) -> NowPlayingSnapshot {
        NowPlayingSnapshot(
            title: WidgetLabels.load()?.nowPlaying,
            artists: WidgetStore.appName,
            isPlaying: false,
            positionMs: 74_000,
            durationMs: 222_000,
            rate: 0,
            updatedAtMs: 0,
            canPlayPause: true,
            canSkipNext: true,
            canSkipPrevious: true,
            canLike: true,
            isLiked: false,
            canShuffle: true,
            isShuffled: false,
            canRepeat: true,
            repeatMode: "OFF",
            artwork: nil,
            palette: palette
        )
    }
}
