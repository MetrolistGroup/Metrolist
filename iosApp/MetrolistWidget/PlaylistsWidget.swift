import AppIntents
import SwiftUI
import WidgetKit

// Written by IosPlaylistWidget in shared/src/iosMain.
struct PlaylistsSnapshot: Decodable {
    struct Pick: Decodable {
        let key: String
        let type: String
        let id: String
        let title: String
        let playLabel: String
        let artwork: String?
        let openUrl: String
        let isLiked: Bool
    }

    let picks: [Pick]

    static func load() -> PlaylistsSnapshot? {
        WidgetStore.decode(PlaylistsSnapshot.self, forKey: "MetrolistWidgetPlaylists")
    }
}

struct PlaylistsEntry: TimelineEntry {
    let date = Date()
    let nowPlaying: NowPlayingSnapshot?
    let playlists: PlaylistsSnapshot?
    let labels: WidgetLabels?
}

struct PlaylistsProvider: TimelineProvider {
    func placeholder(in context: Context) -> PlaylistsEntry {
        PlaylistsEntry(nowPlaying: nil, playlists: nil, labels: nil)
    }

    func getSnapshot(in context: Context, completion: @escaping (PlaylistsEntry) -> Void) {
        completion(PlaylistsEntry(nowPlaying: .load(), playlists: .load(), labels: .load()))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<PlaylistsEntry>) -> Void) {
        let entry = PlaylistsEntry(nowPlaying: .load(), playlists: .load(), labels: .load())
        let policy = entry.nowPlaying?.playingInterval.map { TimelineReloadPolicy.after($0.upperBound) } ?? .never
        completion(Timeline(entries: [entry], policy: policy))
    }
}

struct PlaylistsWidget: Widget {
    var body: some WidgetConfiguration {
        let labels = WidgetLabels.load()
        return StaticConfiguration(kind: "MetrolistPlaylistsWidget", provider: PlaylistsProvider()) { entry in
            PlaylistsWidgetView(entry: entry)
        }
        .configurationDisplayName(labels?.playlists ?? WidgetStore.appName)
        .description(labels?.playlistsDescription ?? "")
        .supportedFamilies([.systemSmall, .systemMedium, .systemLarge])
    }
}

/// A mini player over the library's quick picks: Speed Dial, saved playlists, Liked, Downloaded and My top.
private struct PlaylistsWidgetView: View {
    let entry: PlaylistsEntry
    @Environment(\.widgetFamily) private var family
    @Environment(\.colorScheme) private var colorScheme

    private var snapshot: NowPlayingSnapshot? { entry.nowPlaying }
    private var labels: WidgetLabels? { entry.labels }
    private var picks: [PlaylistsSnapshot.Pick] { entry.playlists?.picks ?? [] }
    private var theme: WidgetTheme { snapshot?.palette?.theme(colorScheme) ?? .system }

    var body: some View {
        content
            .widgetURL(WidgetLinks.player)
            .containerBackground(theme.surface, for: .widget)
    }

    @ViewBuilder private var content: some View {
        switch family {
        case .systemLarge:
            VStack(spacing: 12) {
                miniPlayer(artwork: 64, play: 48)
                if let snapshot, snapshot.hasSong {
                    VStack(spacing: 2) {
                        PlaybackProgress(snapshot: snapshot, theme: theme)
                        PlaybackTimes(snapshot: snapshot, theme: theme)
                    }
                }
                grid(columns: 4, rows: 2)
            }
        case .systemMedium:
            VStack(spacing: 10) {
                miniPlayer(artwork: 44, play: 40)
                grid(columns: 4, rows: 1)
            }
        default:
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 8) {
                    ArtworkView(name: snapshot?.artwork, theme: theme)
                        .frame(width: 40, height: 40)
                        .clipShape(CookieShape(lobes: 12, squiggly: snapshot?.useSquigglyShapes ?? true))
                    Spacer(minLength: 0)
                    playButton(size: 36)
                }
                songText(titleFont: .caption.weight(.semibold), subtitleFont: .caption2)
                Spacer(minLength: 0)
                if let pick = picks.first {
                    // Small widgets ignore links, so the pick plays instead of opening.
                    Button(intent: PlayPlaylistIntent(type: pick.type, id: pick.id, name: pick.title)) {
                        HStack(spacing: 8) {
                            pickArtwork(pick)
                                .frame(width: 28, height: 28)
                            Text(pick.title)
                                .font(.caption.weight(.medium))
                                .foregroundStyle(theme.onSurface)
                                .lineLimit(1)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(pick.playLabel)
                }
            }
        }
    }

    private func songText(titleFont: Font, subtitleFont: Font) -> some View {
        SongText(
            snapshot: snapshot,
            labels: labels,
            theme: theme,
            titleFont: titleFont,
            subtitleFont: subtitleFont,
            idleSubtitle: picks.isEmpty ? nil : labels?.chooseSomethingBelow
        )
    }

    private func miniPlayer(artwork: CGFloat, play: CGFloat) -> some View {
        HStack(spacing: 10) {
            ArtworkView(name: snapshot?.artwork, theme: theme)
                .frame(width: artwork, height: artwork)
                .clipShape(CookieShape(lobes: 12, squiggly: snapshot?.useSquigglyShapes ?? true))
            songText(titleFont: .subheadline.weight(.semibold), subtitleFont: .caption)
                .frame(maxWidth: .infinity, alignment: .leading)
            HStack(spacing: 10) {
                if snapshot?.hasSong == true {
                    PlaybackButton(.previous, snapshot, labels, foreground: theme.onSurface)
                        .frame(width: play * 0.7, height: play * 0.7)
                }
                playButton(size: play)
                if snapshot?.hasSong == true {
                    PlaybackButton(.next, snapshot, labels, foreground: theme.onSurface)
                        .frame(width: play * 0.7, height: play * 0.7)
                }
            }
            .environment(\.layoutDirection, .leftToRight)
        }
    }

    private func playButton(size: CGFloat) -> some View {
        PlaybackButton(command: .playPause, snapshot: snapshot, labels: labels, foreground: theme.onPrimaryContainer, iconScale: 0.4) {
            CookieShape(lobes: 12, squiggly: snapshot?.useSquigglyShapes ?? true).fill(theme.primaryContainer)
        }
        .frame(width: size, height: size)
    }

    // Rows share the height left under the player, and each tile keeps a square cover.
    private func grid(columns: Int, rows: Int) -> some View {
        let visible = Array(picks.prefix(columns * rows))
        return VStack(spacing: 10) {
            ForEach(0..<rows, id: \.self) { row in
                HStack(alignment: .top, spacing: 10) {
                    ForEach(0..<columns, id: \.self) { column in
                        let index = row * columns + column
                        if index < visible.count {
                            tile(visible[index])
                        } else {
                            Color.clear
                        }
                    }
                }
                .frame(maxHeight: .infinity)
            }
        }
        .frame(maxHeight: .infinity)
    }

    // Opens the playlist; the corner button plays it, like the Android widget.
    private func tile(_ pick: PlaylistsSnapshot.Pick) -> some View {
        VStack(spacing: 4) {
            ZStack(alignment: .bottomTrailing) {
                if let url = URL(string: pick.openUrl) {
                    Link(destination: url) {
                        pickArtwork(pick)
                    }
                } else {
                    pickArtwork(pick)
                }
                Button(intent: PlayPlaylistIntent(type: pick.type, id: pick.id, name: pick.title)) {
                    ZStack {
                        Circle().fill(theme.primaryContainer)
                        Image(systemName: "play.fill")
                            .font(.system(size: 9, weight: .bold))
                            .foregroundStyle(theme.onPrimaryContainer)
                    }
                    .frame(width: 22, height: 22)
                }
                .buttonStyle(.plain)
                .padding(3)
                .accessibilityLabel(pick.playLabel)
            }
            .aspectRatio(1, contentMode: .fit)
            Text(pick.title)
                .font(.caption2)
                .foregroundStyle(theme.onSurface)
                .lineLimit(1)
        }
        .frame(maxWidth: .infinity)
    }

    private func pickArtwork(_ pick: PlaylistsSnapshot.Pick) -> some View {
        Group {
            if pick.artwork != nil {
                ArtworkView(name: pick.artwork, theme: theme)
            } else {
                let colors = fallbackColors(pick)
                ZStack {
                    colors.0
                    Image(systemName: pick.isLiked ? "heart.fill" : "play.fill")
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundStyle(colors.1)
                }
            }
        }
        .aspectRatio(1, contentMode: .fit)
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
    }

    private func fallbackColors(_ pick: PlaylistsSnapshot.Pick) -> (Color, Color) {
        switch pick.type {
        case "liked": (theme.tertiaryContainer, theme.onTertiaryContainer)
        case "downloaded": (theme.secondaryContainer, theme.onSecondaryContainer)
        case "top": (theme.primaryContainer, theme.onPrimaryContainer)
        default: (theme.surfaceContainerHighest, theme.onSurfaceVariant)
        }
    }
}
