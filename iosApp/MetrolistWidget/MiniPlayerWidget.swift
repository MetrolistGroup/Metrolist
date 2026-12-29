import SwiftUI
import WidgetKit

@available(iOS 17.0, *)
struct MiniPlayerWidget: Widget {
    var body: some WidgetConfiguration {
        let labels = WidgetLabels.load()
        return StaticConfiguration(kind: "MetrolistMiniPlayerWidget", provider: NowPlayingProvider()) { entry in
            WidgetFamilyReader { MiniPlayerWidgetView(entry: entry, family: $0) }
        }
        .configurationDisplayName(labels?.miniPlayer ?? WidgetStore.appName)
        .description(labels?.miniPlayerDescription ?? "")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

/// A home screen copy of ExpressiveMiniPlayer in shared/src/commonMain, with its colors and sizes.
@available(iOS 17.0, *)
struct MiniPlayerWidgetView: View {
    let entry: NowPlayingEntry
    let family: WidgetFamily
    var isPreview = false
    @Environment(\.colorScheme) private var colorScheme

    private static let buttonSize: CGFloat = 36

    private var snapshot: NowPlayingSnapshot? { entry.snapshot }
    private var layout: WidgetLayout { entry.layouts.miniPlayer }
    private var theme: WidgetTheme { snapshot?.palette?.theme(colorScheme) ?? .system }
    private var groups: [[PlaybackCommand]] { layout.groups(family) }
    private var showsRing: Bool { layout.showsProgress && (snapshot?.durationMs ?? 0) > 0 }

    /// Beside the title there is room for three buttons, or four without the artwork.
    private var buttonsFitBesideTitle: Bool {
        family != .systemSmall && groups.joined().count <= (layout.showsArtwork ? 3 : 4)
    }

    var body: some View {
        Group {
            if buttonsFitBesideTitle {
                HStack(spacing: 8) {
                    track(titleLines: 1)
                    buttons
                }
                .frame(maxHeight: .infinity)
            } else {
                VStack(spacing: 0) {
                    track(titleLines: family == .systemSmall ? 2 : 1)
                    Spacer(minLength: 8)
                    buttons
                }
            }
        }
        .widgetURL(WidgetLinks.player)
        .containerBackground(theme.primaryContainer, for: .widget)
    }

    private func track(titleLines: Int) -> some View {
        HStack(spacing: 12) {
            if layout.showsArtwork {
                artwork
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 15, weight: .semibold))
                    .lineLimit(titleLines)
                if let artist {
                    Text(artist)
                        .font(.system(size: 13))
                        .opacity(0.7)
                        .lineLimit(1)
                }
            }
            .foregroundStyle(theme.onPrimaryContainer)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var title: String {
        guard let snapshot, snapshot.hasSong else { return entry.labels?.notPlaying ?? WidgetStore.appName }
        return snapshot.title ?? entry.labels?.nowPlaying ?? ""
    }

    private var artist: String? {
        guard let snapshot, snapshot.hasSong else { return entry.labels?.tapToOpen }
        return layout.showsArtist ? snapshot.artists : nil
    }

    private var artwork: some View {
        // The artwork shrinks inside the ring, like in the app.
        let size: CGFloat = showsRing ? 38 : 44
        return ArtworkView(name: snapshot?.artwork, theme: theme)
            .frame(width: size, height: size)
            .clipShape(layout.cookieArtwork == false ? AnyShape(Circle()) : AnyShape(CookieShape(lobes: 9, depth: 0.14)))
            .frame(width: 44, height: 44)
            .overlay {
                if showsRing {
                    progressRing.frame(width: 54, height: 54)
                }
            }
    }

    @ViewBuilder private var progressRing: some View {
        if isPreview {
            // Only WidgetKit draws a circular timer as a ring; an app shows a spinner.
            TimelineView(.periodic(from: .now, by: 1)) { ring(progress: snapshot?.progress(at: $0.date) ?? 0) }
        } else if let interval = snapshot?.playingInterval {
            ProgressView(timerInterval: interval, countsDown: false, label: { EmptyView() }, currentValueLabel: { EmptyView() })
                .progressViewStyle(.circular)
                .tint(theme.onPrimaryContainer)
        } else {
            ring(progress: snapshot?.progress ?? 0)
        }
    }

    private func ring(progress: Double) -> some View {
        ZStack {
            Circle().stroke(theme.onPrimaryContainer.opacity(0.25), lineWidth: 3)
            Circle()
                .trim(from: 0, to: progress)
                .stroke(theme.onPrimaryContainer, style: StrokeStyle(lineWidth: 3, lineCap: .round))
                .rotationEffect(.degrees(-90))
        }
        .padding(1.5)
        .accessibilityHidden(true)
    }

    private var buttons: some View {
        HStack(spacing: 8) {
            ForEach(Array(groups.enumerated()), id: \.offset) { _, group in
                HStack(spacing: 0) {
                    ForEach(group, id: \.self) { button($0, grouped: group.count > 1) }
                }
                .background {
                    if group.count > 1 {
                        Capsule().fill(theme.onPrimary)
                    }
                }
            }
        }
        .environment(\.layoutDirection, .leftToRight)
    }

    private func button(_ command: PlaybackCommand, grouped: Bool) -> some View {
        let isPlay = command == .playPause
        let isLiked = command == .like && snapshot?.isLiked == true
        // A liked song colors only its heart, like in the app.
        let isOn = command != .like && command.isOn(snapshot)
        let foreground = isPlay ? theme.onPrimary : isLiked ? theme.error : isOn ? theme.onTertiaryContainer : theme.primary
        return PlaybackButton(command: command, snapshot: snapshot, labels: entry.labels, foreground: foreground, iconScale: 0.45) {
            if isPlay {
                Circle().fill(theme.primary)
            } else if isOn {
                Circle().fill(theme.tertiaryContainer)
            } else if !grouped {
                Circle().fill(theme.onPrimary)
            }
        }
        .frame(width: Self.buttonSize, height: Self.buttonSize)
    }
}
