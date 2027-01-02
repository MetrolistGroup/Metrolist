import AppIntents
import SwiftUI
import WidgetKit

@available(iOS 17.0, *)
struct MusicPlayerWidget: Widget {
    var body: some WidgetConfiguration {
        let labels = WidgetLabels.load()
        // Kept from the first widget release so placed widgets survive updates.
        return StaticConfiguration(kind: "MetrolistNowPlayingWidget", provider: NowPlayingProvider()) { entry in
            WidgetFamilyReader { MusicPlayerWidgetView(entry: entry, family: $0) }
        }
        .configurationDisplayName(labels?.musicPlayer ?? WidgetStore.appName)
        .description(labels?.musicPlayerDescription ?? "")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge, .accessoryCircular, .accessoryRectangular, .accessoryInline])
    }
}

@available(iOS 17.0, *)
struct ExpressivePlayerWidget: Widget {
    var body: some WidgetConfiguration {
        let labels = WidgetLabels.load()
        return StaticConfiguration(kind: "MetrolistExpressiveWidget", provider: NowPlayingProvider()) { entry in
            WidgetFamilyReader { ExpressivePlayerWidgetView(entry: entry, family: $0) }
        }
        .configurationDisplayName(labels?.expressivePlayer ?? WidgetStore.appName)
        .description(labels?.expressivePlayerDescription ?? "")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

@available(iOS 17.0, *)
struct TurntableWidget: Widget {
    var body: some WidgetConfiguration {
        let labels = WidgetLabels.load()
        return StaticConfiguration(kind: "MetrolistTurntableWidget", provider: NowPlayingProvider()) { entry in
            WidgetFamilyReader { TurntableWidgetView(entry: entry, family: $0) }
        }
        .configurationDisplayName(labels?.turntable ?? WidgetStore.appName)
        .description(labels?.turntableDescription ?? "")
        .supportedFamilies([.systemSmall, .systemLarge])
    }
}

@available(iOS 17.0, *)
enum PlaybackCommand: String, CaseIterable {
    // Match WidgetControl priority when the actual widget is narrower than its family preview.
    case playPause
    case next
    case previous
    case like
    case shuffle
    case `repeat`

    /// Matches the names of WidgetControl in shared/src/commonMain.
    init?(control: String) {
        switch control {
        case "PREVIOUS": self = .previous
        case "PLAY_PAUSE": self = .playPause
        case "NEXT": self = .next
        case "LIKE": self = .like
        case "SHUFFLE": self = .shuffle
        case "REPEAT": self = .repeat
        default: return nil
        }
    }

    /// Whether the button is a toggle that is currently on.
    func isOn(_ snapshot: NowPlayingSnapshot?) -> Bool {
        switch self {
        case .like: snapshot?.isLiked == true
        case .shuffle: snapshot?.isShuffled == true
        case .repeat: snapshot?.repeatMode == "ALL" || snapshot?.repeatMode == "ONE"
        case .previous, .playPause, .next: false
        }
    }
}

/// A playback button driving PlaybackControlIntent.
@available(iOS 17.0, *)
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
        case .shuffle: "shuffle"
        case .repeat: snapshot?.repeatMode == "ONE" ? "repeat.1" : "repeat"
        }
    }

    private var enabled: Bool {
        guard let snapshot else { return false }
        switch command {
        case .previous: return snapshot.canSkipPrevious
        case .playPause: return snapshot.canPlayPause
        case .next: return snapshot.canSkipNext
        case .like: return snapshot.canLike == true
        case .shuffle: return snapshot.canShuffle == true
        case .repeat: return snapshot.canRepeat == true
        }
    }

    private var label: String {
        switch command {
        case .previous: labels?.previous ?? ""
        case .playPause: labels?.playPause ?? ""
        case .next: labels?.next ?? ""
        case .like: (isLiked ? labels?.unlike : labels?.like) ?? ""
        case .shuffle: (snapshot?.isShuffled == true ? labels?.shuffleOff : labels?.shuffleOn) ?? ""
        case .repeat:
            switch snapshot?.repeatMode {
            case "ALL": labels?.repeatAll ?? ""
            case "ONE": labels?.repeatOne ?? ""
            default: labels?.repeatOff ?? ""
            }
        }
    }
}

@available(iOS 17.0, *)
extension PlaybackButton where Background == EmptyView {
    init(_ command: PlaybackCommand, _ snapshot: NowPlayingSnapshot?, _ labels: WidgetLabels?, foreground: Color, iconScale: CGFloat = 0.6) {
        self.init(command: command, snapshot: snapshot, labels: labels, foreground: foreground, iconScale: iconScale) { EmptyView() }
    }
}

/// The chosen buttons in one row. Buttons of one group are connected.
@available(iOS 17.0, *)
struct PlaybackButtonRow: View {
    let groups: [[PlaybackCommand]]
    let snapshot: NowPlayingSnapshot?
    let labels: WidgetLabels?
    let theme: WidgetTheme
    let playSize: CGFloat
    let sideSize: CGFloat
    /// Spreads the groups over the full width instead of packing them.
    var spread = true
    var scallopedPlay = false

    var body: some View {
        HStack(spacing: spread ? 0 : 6) {
            ForEach(Array(groups.enumerated()), id: \.offset) { index, group in
                if spread, index > 0 {
                    Spacer(minLength: 0)
                }
                HStack(spacing: 0) {
                    ForEach(group, id: \.self) { button($0, segment: WidgetSegment($0, in: group)) }
                }
            }
        }
        .environment(\.layoutDirection, .leftToRight)
        .frame(maxWidth: spread ? .infinity : nil)
    }

    @ViewBuilder private func button(_ command: PlaybackCommand, segment: WidgetSegment?) -> some View {
        if command == .playPause {
            PlaybackButton(command: command, snapshot: snapshot, labels: labels, foreground: scallopedPlay ? theme.onPrimaryContainer : theme.onPrimary) {
                if let segment {
                    segment.fill(scallopedPlay ? theme.primaryContainer : theme.primary)
                } else if scallopedPlay {
                    CookieShape(lobes: 12).fill(theme.primaryContainer)
                } else {
                    Circle().fill(theme.primary)
                }
            }
            // Connected buttons share one height.
            .frame(width: playSize, height: segment == nil ? playSize : sideSize)
        } else if command.isOn(snapshot) {
            PlaybackButton(command: command, snapshot: snapshot, labels: labels, foreground: theme.onTertiaryContainer, iconScale: 0.5) {
                if let segment {
                    segment.selected(true).fill(theme.tertiaryContainer)
                } else {
                    Circle().fill(theme.tertiaryContainer)
                }
            }
            .frame(width: sideSize, height: sideSize)
        } else if let segment {
            PlaybackButton(command: command, snapshot: snapshot, labels: labels, foreground: theme.onSecondaryContainer, iconScale: 0.5) {
                segment.fill(theme.secondaryContainer)
            }
            .frame(width: sideSize, height: sideSize)
        } else {
            PlaybackButton(command, snapshot, labels, foreground: theme.onSurface, iconScale: 0.55)
                .frame(width: sideSize, height: sideSize)
        }
    }
}

/// Elapsed progress that keeps moving while the track plays. Transport controls and progress stay left to right in RTL languages.
@available(iOS 17.0, *)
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

@available(iOS 17.0, *)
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

@available(iOS 17.0, *)
struct SongText: View {
    let snapshot: NowPlayingSnapshot?
    let labels: WidgetLabels?
    let theme: WidgetTheme
    var titleFont: Font = .headline
    var subtitleFont: Font = .subheadline
    var alignment: HorizontalAlignment = .leading
    var titleLines = 1
    var idleSubtitle: String?
    var showsArtist = true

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
        return showsArtist ? snapshot.artists : nil
    }
}

@available(iOS 17.0, *)
struct MusicPlayerWidgetView: View {
    let entry: NowPlayingEntry
    let family: WidgetFamily
    @Environment(\.colorScheme) private var colorScheme

    private var snapshot: NowPlayingSnapshot? { entry.snapshot }
    private var labels: WidgetLabels? { entry.labels }
    private var layout: WidgetLayout { entry.layouts.music }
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
                if layout.showsArtwork {
                    artwork(corner: 12)
                        .frame(width: 48, height: 48)
                }
                SongText(snapshot: snapshot, labels: labels, theme: theme, titleFont: .subheadline.weight(.semibold), subtitleFont: .caption, titleLines: 2, showsArtist: layout.showsArtist)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            Spacer(minLength: 0)
            if layout.showsProgress {
                PlaybackProgress(snapshot: snapshot, theme: theme)
            }
            controls(playSize: 38, sideSize: 28)
        }
    }

    private var medium: some View {
        HStack(spacing: 14) {
            if layout.showsArtwork {
                artwork(corner: 18)
                    .aspectRatio(1, contentMode: .fit)
            }
            VStack(alignment: .leading, spacing: 4) {
                SongText(snapshot: snapshot, labels: labels, theme: theme, showsArtist: layout.showsArtist)
                Spacer(minLength: 0)
                timeline
                controls(playSize: 36, sideSize: 28)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var large: some View {
        VStack(spacing: 12) {
            if layout.showsArtwork {
                artwork(corner: 24)
                    .aspectRatio(1, contentMode: .fit)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .layoutPriority(-1)
            } else {
                Spacer(minLength: 0)
            }
            SongText(snapshot: snapshot, labels: labels, theme: theme, titleFont: .title3.weight(.semibold), alignment: .center, showsArtist: layout.showsArtist)
                .multilineTextAlignment(.center)
            timeline
            controls(playSize: 52, sideSize: 40)
            if !layout.showsArtwork {
                Spacer(minLength: 0)
            }
        }
    }

    @ViewBuilder private var timeline: some View {
        if let snapshot, snapshot.hasSong, layout.showsProgress {
            VStack(spacing: 2) {
                PlaybackProgress(snapshot: snapshot, theme: theme)
                if layout.showsTimes {
                    PlaybackTimes(snapshot: snapshot, theme: theme)
                }
            }
        }
    }

    private func artwork(corner: CGFloat) -> some View {
        ArtworkView(name: snapshot?.artwork, theme: theme)
            .aspectRatio(1, contentMode: .fit)
            .clipShape(RoundedRectangle(cornerRadius: corner, style: .continuous))
    }

    private func controls(playSize: CGFloat, sideSize: CGFloat) -> some View {
        let groups = layout.groups(family)
        let buttons = groups.flatMap { $0 }
        let priority = PlaybackCommand.allCases.filter { buttons.contains($0) }
        let extra = buttons.contains(.playPause) ? playSize - sideSize : 0
        return GeometryReader { proxy in
            let slots = max(1, Int((proxy.size.width - extra) / sideSize))
            let kept = priority.prefix(slots)
            let visible = groups.map { group in group.filter { kept.contains($0) } }.filter { !$0.isEmpty }
            PlaybackButtonRow(groups: visible, snapshot: snapshot, labels: labels, theme: theme, playSize: playSize, sideSize: sideSize)
        }
        .frame(height: sideSize + extra)
    }
}

/// Pill artwork that plays or pauses, over two scalloped skip buttons.
@available(iOS 17.0, *)
struct ExpressivePlayerWidgetView: View {
    let entry: NowPlayingEntry
    let family: WidgetFamily
    @Environment(\.colorScheme) private var colorScheme

    private var snapshot: NowPlayingSnapshot? { entry.snapshot }
    private var theme: WidgetTheme { snapshot?.palette?.theme(colorScheme) ?? .system }

    var body: some View {
        VStack(spacing: 8) {
            PlaybackButton(command: .playPause, snapshot: snapshot, labels: entry.labels, foreground: showsArtwork ? .white : theme.onPrimaryContainer, iconScale: 0.4) {
                Group {
                    if showsArtwork {
                        ZStack {
                            ArtworkView(name: snapshot?.artwork, theme: theme)
                            Color.black.opacity(0.35)
                        }
                    } else {
                        theme.primaryContainer
                    }
                }
                .clipShape(Capsule())
            }
            GeometryReader { proxy in
                let groups = entry.layouts.expressive.groups(family)
                let gaps = CGFloat(max(0, groups.count - 1)) * 8
                let count = groups.reduce(0) { $0 + $1.count }
                let unit = max(0, proxy.size.width - gaps) / CGFloat(max(1, count))
                HStack(spacing: 8) {
                    ForEach(Array(groups.enumerated()), id: \.offset) { _, group in
                        HStack(spacing: 0) {
                            ForEach(group, id: \.self) { button($0, segment: WidgetSegment($0, in: group), width: unit) }
                        }
                        .frame(width: unit * CGFloat(group.count))
                    }
                }
            }
            .environment(\.layoutDirection, .leftToRight)
        }
        .widgetURL(WidgetLinks.player)
        .containerBackground(theme.surface, for: .widget)
    }

    private var showsArtwork: Bool { entry.layouts.expressive.showsArtwork }

    private func button(_ command: PlaybackCommand, segment: WidgetSegment?, width: CGFloat) -> some View {
        let isOn = command.isOn(snapshot)
        return PlaybackButton(command: command, snapshot: snapshot, labels: entry.labels, foreground: isOn ? theme.onTertiaryContainer : theme.onSecondaryContainer, iconScale: 0.32) {
            if let segment {
                // As tall as the scalloped buttons beside it.
                segment.selected(isOn).fill(isOn ? theme.tertiaryContainer : theme.secondaryContainer)
                    .frame(maxHeight: width)
            } else if isOn {
                CookieShape(lobes: 9, depth: 0.14).fill(theme.tertiaryContainer)
            } else {
                CookieShape(lobes: 12).fill(theme.secondaryContainer)
            }
        }
    }
}

/// Scalloped artwork with a button group in each corner.
@available(iOS 17.0, *)
struct TurntableWidgetView: View {
    let entry: NowPlayingEntry
    let family: WidgetFamily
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
                    .clipShape(CookieShape(lobes: 12))
                // The app writes the groups in this order, see WidgetCorner in shared/src/commonMain.
                ForEach(Array(zip(Self.corners, entry.layouts.turntable.groups(family)).enumerated()), id: \.offset) { _, corner in
                    group(corner.1, size: button)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: corner.0)
                }
            }
            .frame(width: side, height: side)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .widgetURL(WidgetLinks.player)
        .containerBackground(theme.surface, for: .widget)
    }

    private static let corners: [Alignment] = [.topTrailing, .bottomLeading, .bottomTrailing, .topLeading]

    private func group(_ commands: [PlaybackCommand], size: CGFloat) -> some View {
        HStack(spacing: 0) {
            ForEach(commands, id: \.self) { button($0, segment: WidgetSegment($0, in: commands)).frame(width: size, height: size) }
        }
        .environment(\.layoutDirection, .leftToRight)
    }

    private func button(_ command: PlaybackCommand, segment: WidgetSegment?) -> some View {
        let isPlay = command == .playPause
        let isOn = command.isOn(snapshot)
        let foreground = isPlay ? theme.onPrimaryContainer : isOn ? theme.onTertiaryContainer : theme.onSurface
        return PlaybackButton(command: command, snapshot: snapshot, labels: entry.labels, foreground: foreground, iconScale: 0.42) {
            if let segment {
                segment.selected(isOn)
                    .fill(isPlay ? theme.primaryContainer : isOn ? theme.tertiaryContainer : theme.surfaceContainerHighest)
            } else if isPlay {
                CookieShape(lobes: 12).fill(theme.primaryContainer)
            } else if isOn {
                CookieShape(lobes: 9, depth: 0.14).fill(theme.tertiaryContainer)
            } else {
                Circle().fill(theme.surfaceContainerHighest)
            }
        }
    }
}

@available(iOS 17.0, *)
extension WidgetFamily {
    var isAccessory: Bool {
        switch self {
        case .accessoryCircular, .accessoryRectangular, .accessoryInline: true
        default: false
        }
    }
}
