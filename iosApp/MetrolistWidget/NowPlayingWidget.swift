import AppIntents
import SwiftUI
import WidgetKit

struct MusicPlayerWidget: Widget {
    var body: some WidgetConfiguration {
        let labels = WidgetLabels.load()
        // Kept from the first widget release so placed widgets survive updates.
        return StaticConfiguration(kind: "MetrolistNowPlayingWidget", provider: NowPlayingProvider()) { entry in
            MusicPlayerWidgetView(entry: entry)
        }
        .configurationDisplayName(labels?.musicPlayer ?? WidgetStore.appName)
        .description(labels?.musicPlayerDescription ?? "")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge, .accessoryCircular, .accessoryRectangular, .accessoryInline])
    }
}

struct ExpressivePlayerWidget: Widget {
    var body: some WidgetConfiguration {
        let labels = WidgetLabels.load()
        return StaticConfiguration(kind: "MetrolistExpressiveWidget", provider: NowPlayingProvider()) { entry in
            ExpressivePlayerWidgetView(entry: entry)
        }
        .configurationDisplayName(labels?.expressivePlayer ?? WidgetStore.appName)
        .description(labels?.expressivePlayerDescription ?? "")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

struct TurntableWidget: Widget {
    var body: some WidgetConfiguration {
        let labels = WidgetLabels.load()
        return StaticConfiguration(kind: "MetrolistTurntableWidget", provider: NowPlayingProvider()) { entry in
            TurntableWidgetView(entry: entry)
        }
        .configurationDisplayName(labels?.turntable ?? WidgetStore.appName)
        .description(labels?.turntableDescription ?? "")
        .supportedFamilies([.systemSmall, .systemLarge])
    }
}

enum PlaybackCommand: String {
    case previous
    case playPause
    case next
    case like
}

/// Prev, play/pause, next and like buttons driving PlaybackControlIntent.
struct PlaybackButton<Background: View>: View {
    let command: PlaybackCommand
    let snapshot: NowPlayingSnapshot?
    let labels: WidgetLabels?
    let foreground: Color
    var iconScale: CGFloat = 0.45
    @ViewBuilder let background: () -> Background

    var body: some View {
        Button(intent: PlaybackControlIntent(command: command.rawValue)) {
            GeometryReader { proxy in
                ZStack {
                    background()
                    Image(systemName: symbol)
                        .font(.system(size: min(proxy.size.width, proxy.size.height) * iconScale, weight: .semibold))
                        .foregroundStyle(foreground)
                }
                .frame(width: proxy.size.width, height: proxy.size.height)
                .contentShape(Rectangle())
            }
        }
        .buttonStyle(.plain)
        .disabled(!enabled)
        .opacity(enabled ? 1 : 0.38)
        .accessibilityLabel(label)
    }

    private var isLiked: Bool { snapshot?.isLiked == true }

    private var symbol: String {
        switch command {
        case .previous: "backward.fill"
        case .playPause: snapshot?.showsPlaying == true ? "pause.fill" : "play.fill"
        case .next: "forward.fill"
        case .like: isLiked ? "heart.fill" : "heart"
        }
    }

    private var enabled: Bool {
        guard let snapshot else { return false }
        switch command {
        case .previous: return snapshot.canSkipPrevious
        case .playPause: return snapshot.canPlayPause
        case .next: return snapshot.canSkipNext
        case .like: return snapshot.canLike == true
        }
    }

    private var label: String {
        switch command {
        case .previous: labels?.previous ?? ""
        case .playPause: labels?.playPause ?? ""
        case .next: labels?.next ?? ""
        case .like: (isLiked ? labels?.unlike : labels?.like) ?? ""
        }
    }
}

extension PlaybackButton where Background == EmptyView {
    init(_ command: PlaybackCommand, _ snapshot: NowPlayingSnapshot?, _ labels: WidgetLabels?, foreground: Color, iconScale: CGFloat = 0.6) {
        self.init(command: command, snapshot: snapshot, labels: labels, foreground: foreground, iconScale: iconScale) { EmptyView() }
    }
}

/// Elapsed progress that keeps moving while the track plays. Transport controls and progress stay left to right in RTL languages.
struct PlaybackProgress: View {
    let snapshot: NowPlayingSnapshot?
    let theme: WidgetTheme

    var body: some View {
        Group {
            if let interval = snapshot?.playingInterval {
                ProgressView(timerInterval: interval, countsDown: false, label: { EmptyView() }, currentValueLabel: { EmptyView() })
            } else {
                ProgressView(value: snapshot?.progress ?? 0)
            }
        }
        .environment(\.layoutDirection, .leftToRight)
        .tint(theme.primary)
    }
}

struct PlaybackTimes: View {
    let snapshot: NowPlayingSnapshot
    let theme: WidgetTheme

    var body: some View {
        HStack {
            if let interval = snapshot.playingInterval {
                // A timer counts wall-clock seconds, which only match the track position at normal speed.
                if snapshot.rate == 1 {
                    Text(timerInterval: interval, countsDown: false)
                }
            } else {
                Text(formatPlaybackTime(snapshot.positionMs))
            }
            Spacer(minLength: 4)
            Text(formatPlaybackTime(snapshot.durationMs))
        }
        .environment(\.layoutDirection, .leftToRight)
        .font(.caption2.monospacedDigit())
        .foregroundStyle(theme.onSurfaceVariant)
    }
}

struct SongText: View {
    let snapshot: NowPlayingSnapshot?
    let labels: WidgetLabels?
    let theme: WidgetTheme
    var titleFont: Font = .headline
    var subtitleFont: Font = .subheadline
    var alignment: HorizontalAlignment = .leading
    var titleLines = 1
    var idleSubtitle: String?

    var body: some View {
        VStack(alignment: alignment, spacing: 2) {
            Text(title)
                .font(titleFont)
                .foregroundStyle(theme.onSurface)
                .lineLimit(titleLines)
            if let subtitle {
                Text(subtitle)
                    .font(subtitleFont)
                    .foregroundStyle(theme.onSurfaceVariant)
                    .lineLimit(1)
            }
        }
    }

    private var title: String {
        guard let snapshot, snapshot.hasSong else { return labels?.notPlaying ?? WidgetStore.appName }
        return snapshot.title ?? labels?.nowPlaying ?? ""
    }

    private var subtitle: String? {
        guard let snapshot, snapshot.hasSong else { return idleSubtitle ?? labels?.tapToOpen }
        return snapshot.artists
    }
}

private struct MusicPlayerWidgetView: View {
    let entry: NowPlayingEntry
    @Environment(\.widgetFamily) private var family
    @Environment(\.colorScheme) private var colorScheme

    private var snapshot: NowPlayingSnapshot? { entry.snapshot }
    private var labels: WidgetLabels? { entry.labels }
    private var theme: WidgetTheme { snapshot?.palette?.theme(colorScheme) ?? .system }

    var body: some View {
        content
            .widgetURL(WidgetLinks.player)
            .containerBackground(for: .widget) {
                if family.isAccessory {
                    Color.clear
                } else {
                    theme.surface
                }
            }
    }

    @ViewBuilder private var content: some View {
        switch family {
        case .accessoryCircular:
            ZStack {
                AccessoryWidgetBackground()
                PlaybackButton(.playPause, snapshot, labels, foreground: .primary, iconScale: 0.4)
                    .widgetAccentable()
            }
        case .accessoryRectangular:
            VStack(alignment: .leading, spacing: 2) {
                Text(snapshot?.hasSong == true ? snapshot?.title ?? "" : labels?.notPlaying ?? WidgetStore.appName)
                    .font(.headline)
                    .widgetAccentable()
                    .lineLimit(1)
                if snapshot?.hasSong == true, let artists = snapshot?.artists {
                    Text(artists)
                        .font(.caption)
                        .lineLimit(1)
                }
                PlaybackProgress(snapshot: snapshot, theme: .system)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        case .accessoryInline:
            Label {
                Text(snapshot?.hasSong == true ? [snapshot?.title, snapshot?.artists].compactMap { $0 }.joined(separator: " · ") : labels?.notPlaying ?? WidgetStore.appName)
            } icon: {
                Image(systemName: snapshot?.showsPlaying == true ? "play.fill" : "music.note")
            }
        case .systemMedium:
            medium
        case .systemLarge:
            large
        default:
            small
        }
    }

    private var small: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(spacing: 10) {
                artwork(corner: 12)
                    .frame(width: 48, height: 48)
                SongText(snapshot: snapshot, labels: labels, theme: theme, titleFont: .subheadline.weight(.semibold), subtitleFont: .caption, titleLines: 2)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            Spacer(minLength: 0)
            PlaybackProgress(snapshot: snapshot, theme: theme)
            controls(playSize: 40, sideSize: 32)
        }
    }

    private var medium: some View {
        HStack(spacing: 14) {
            artwork(corner: 18)
                .aspectRatio(1, contentMode: .fit)
            VStack(alignment: .leading, spacing: 4) {
                SongText(snapshot: snapshot, labels: labels, theme: theme)
                Spacer(minLength: 0)
                if let snapshot, snapshot.hasSong {
                    VStack(spacing: 2) {
                        PlaybackProgress(snapshot: snapshot, theme: theme)
                        PlaybackTimes(snapshot: snapshot, theme: theme)
                    }
                }
                controls(playSize: 36, sideSize: 28, like: true)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var large: some View {
        VStack(spacing: 12) {
            artwork(corner: 24)
                .aspectRatio(1, contentMode: .fit)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .layoutPriority(-1)
            SongText(snapshot: snapshot, labels: labels, theme: theme, titleFont: .title3.weight(.semibold), alignment: .center)
                .multilineTextAlignment(.center)
            if let snapshot, snapshot.hasSong {
                VStack(spacing: 2) {
                    PlaybackProgress(snapshot: snapshot, theme: theme)
                    PlaybackTimes(snapshot: snapshot, theme: theme)
                }
            }
            controls(playSize: 52, sideSize: 40, like: true)
        }
    }

    private func artwork(corner: CGFloat) -> some View {
        ArtworkView(name: snapshot?.artwork, theme: theme)
            .aspectRatio(1, contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: corner, style: .continuous))
    }

    private func controls(playSize: CGFloat, sideSize: CGFloat, like: Bool = false) -> some View {
        HStack(spacing: 0) {
            if like {
                PlaybackButton(.like, snapshot, labels, foreground: theme.onSurfaceVariant)
                    .frame(width: sideSize, height: sideSize)
                Spacer(minLength: 0)
            }
            PlaybackButton(.previous, snapshot, labels, foreground: theme.onSurface)
                .frame(width: sideSize, height: sideSize)
            Spacer(minLength: 0)
            PlaybackButton(command: .playPause, snapshot: snapshot, labels: labels, foreground: theme.onPrimary) {
                Circle().fill(theme.primary)
            }
            .frame(width: playSize, height: playSize)
            Spacer(minLength: 0)
            PlaybackButton(.next, snapshot, labels, foreground: theme.onSurface)
                .frame(width: sideSize, height: sideSize)
        }
        .environment(\.layoutDirection, .leftToRight)
        .frame(maxWidth: .infinity)
    }
}

/// Pill artwork that plays or pauses, over two scalloped skip buttons.
private struct ExpressivePlayerWidgetView: View {
    let entry: NowPlayingEntry
    @Environment(\.colorScheme) private var colorScheme

    private var snapshot: NowPlayingSnapshot? { entry.snapshot }
    private var theme: WidgetTheme { snapshot?.palette?.theme(colorScheme) ?? .system }

    var body: some View {
        VStack(spacing: 8) {
            PlaybackButton(command: .playPause, snapshot: snapshot, labels: entry.labels, foreground: .white, iconScale: 0.4) {
                ZStack {
                    ArtworkView(name: snapshot?.artwork, theme: theme)
                    Color.black.opacity(0.35)
                }
                .clipShape(Capsule())
            }
            HStack(spacing: 8) {
                skip(.previous)
                skip(.next)
            }
            .environment(\.layoutDirection, .leftToRight)
        }
        .widgetURL(WidgetLinks.player)
        .containerBackground(theme.surface, for: .widget)
    }

    private func skip(_ command: PlaybackCommand) -> some View {
        PlaybackButton(command: command, snapshot: snapshot, labels: entry.labels, foreground: theme.onSecondaryContainer, iconScale: 0.32) {
            CookieShape(lobes: 12, squiggly: snapshot?.useSquigglyShapes ?? true).fill(theme.secondaryContainer)
        }
    }
}

/// Scalloped artwork with skip, play and like buttons in its corners.
private struct TurntableWidgetView: View {
    let entry: NowPlayingEntry
    @Environment(\.colorScheme) private var colorScheme

    private var snapshot: NowPlayingSnapshot? { entry.snapshot }
    private var theme: WidgetTheme { snapshot?.palette?.theme(colorScheme) ?? .system }

    var body: some View {
        GeometryReader { proxy in
            let side = min(proxy.size.width, proxy.size.height)
            let button = side * 0.3
            ZStack {
                ArtworkView(name: snapshot?.artwork, theme: theme)
                    .frame(width: side * 0.92, height: side * 0.92)
                    .clipShape(CookieShape(lobes: 12, squiggly: snapshot?.useSquigglyShapes ?? true))
                HStack(spacing: 0) {
                    PlaybackButton(.previous, snapshot, entry.labels, foreground: theme.onSurface)
                    PlaybackButton(.next, snapshot, entry.labels, foreground: theme.onSurface)
                }
                .environment(\.layoutDirection, .leftToRight)
                .padding(.horizontal, button * 0.12)
                .frame(width: button * 1.9, height: button * 0.8)
                .background(Capsule().fill(theme.surfaceContainerHighest))
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topTrailing)
                PlaybackButton(command: .playPause, snapshot: snapshot, labels: entry.labels, foreground: theme.onPrimaryContainer) {
                    CookieShape(lobes: 12, squiggly: snapshot?.useSquigglyShapes ?? true).fill(theme.primaryContainer)
                }
                .frame(width: button, height: button)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
                PlaybackButton(command: .like, snapshot: snapshot, labels: entry.labels, foreground: likeForeground, iconScale: 0.4) {
                    if snapshot?.isLiked == true {
                        CookieShape(lobes: 9, depth: 0.14, squiggly: snapshot?.useSquigglyShapes ?? true).fill(theme.tertiaryContainer)
                    } else {
                        Circle().fill(theme.surfaceContainerHighest)
                    }
                }
                .frame(width: button, height: button)
                .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
            }
            .frame(width: side, height: side)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .widgetURL(WidgetLinks.player)
        .containerBackground(theme.surface, for: .widget)
    }

    private var likeForeground: Color {
        snapshot?.isLiked == true ? theme.onTertiaryContainer : theme.onSurfaceVariant
    }
}

extension WidgetFamily {
    var isAccessory: Bool {
        switch self {
        case .accessoryCircular, .accessoryRectangular, .accessoryInline: true
        default: false
        }
    }
}
