import SwiftUI
import UIKit
import WidgetKit

/// App group storage written by IosWidgets in shared/src/iosMain.
@available(iOS 17.0, *)
enum WidgetStore {
    // SideStore registers the app group under the signing team, as group.com.metrolist.MetrolistApp.TEAMID, and only
    // the embedded provisioning profile names it. IosWidgets in shared/src/iosMain resolves it the same way.
    static let group: String? = {
        guard let configured = Bundle.main.object(forInfoDictionaryKey: "MetrolistWidgetAppGroupIdentifier") as? String,
              !configured.isEmpty
        else { return nil }
        let provisioned = provisionedGroups()
        let candidates = provisioned.filter { $0.lowercased().hasPrefix(configured.lowercased()) } + [configured] + provisioned
        return candidates.first { FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: $0) != nil } ?? configured
    }()

    private static func provisionedGroups() -> [String] {
        // The profile is a CMS envelope around an XML property list.
        guard let url = Bundle.main.url(forResource: "embedded", withExtension: "mobileprovision"),
              let data = try? Data(contentsOf: url),
              let start = data.range(of: Data("<?xml".utf8)),
              let end = data.range(of: Data("</plist>".utf8), in: start.lowerBound..<data.endIndex),
              let profile = try? PropertyListSerialization.propertyList(from: data[start.lowerBound..<end.upperBound], format: nil) as? [String: Any],
              let entitlements = profile["Entitlements"] as? [String: Any]
        else { return [] }
        return entitlements["com.apple.security.application-groups"] as? [String] ?? []
    }

    static var appName: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleDisplayName") as? String ?? ""
    }

    static func decode<Value: Decodable>(_ type: Value.Type, forKey key: String) -> Value? {
        guard let group, let json = UserDefaults(suiteName: group)?.string(forKey: key) else { return nil }
        return try? JSONDecoder().decode(type, from: Data(json.utf8))
    }

    static func image(_ name: String?) -> UIImage? {
        guard let name, let group,
              let container = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)
        else { return nil }
        return UIImage(contentsOfFile: container.appendingPathComponent("Widgets").appendingPathComponent(name).path)
    }
}

@available(iOS 17.0, *)
enum WidgetLinks {
    static let player = URL(string: "metrolist://player")

    // Metrolist only records for a link carrying the token it stored for the widget; see IosWidgets.isRecognizeLink.
    static var recognize: URL? {
        guard let group = WidgetStore.group,
              let token = UserDefaults(suiteName: group)?.string(forKey: "MetrolistWidgetRecognizeToken")
        else { return URL(string: "metrolist://recognize") }
        return URL(string: "metrolist://recognize?token=\(token)")
    }
}

// Written by IosWidgetLabels in shared/src/iosMain; the widget has no string catalog of its own.
@available(iOS 17.0, *)
struct WidgetLabels: Decodable {
    let musicPlayer: String
    let musicPlayerDescription: String
    let expressivePlayer: String
    let expressivePlayerDescription: String
    let turntable: String
    let turntableDescription: String
    let playlists: String
    let playlistsDescription: String
    let recognizer: String
    let recognizerDescription: String
    let nowPlaying: String
    let notPlaying: String
    let tapToOpen: String
    let chooseSomethingBelow: String
    let play: String
    let pause: String
    let playPause: String
    let next: String
    let previous: String
    let like: String
    let unlike: String
    // Missing from labels stored before the app first runs after an update.
    let miniPlayer: String?
    let miniPlayerDescription: String?
    let shuffleOn: String?
    let shuffleOff: String?
    let repeatOff: String?
    let repeatOne: String?
    let repeatAll: String?
    let tapToIdentify: String
    let listening: String
    let identifying: String
    let noMatch: String
    let identifySong: String
    let openResult: String
    let recognitionFailed: String

    static func load() -> WidgetLabels? {
        WidgetStore.decode(WidgetLabels.self, forKey: "MetrolistWidgetLabels")
    }
}

@available(iOS 17.0, *)
struct WidgetTheme {
    let primary: Color
    let onPrimary: Color
    let primaryContainer: Color
    let onPrimaryContainer: Color
    let secondaryContainer: Color
    let onSecondaryContainer: Color
    let tertiaryContainer: Color
    let onTertiaryContainer: Color
    let surface: Color
    let surfaceContainerHighest: Color
    let onSurface: Color
    let onSurfaceVariant: Color
    let error: Color

    /// Used until Metrolist has written its theme.
    static var system: WidgetTheme {
        WidgetTheme(
            primary: .accentColor,
            onPrimary: Color(UIColor.systemBackground),
            primaryContainer: Color(UIColor.tertiarySystemFill),
            onPrimaryContainer: .primary,
            secondaryContainer: Color(UIColor.secondarySystemFill),
            onSecondaryContainer: .primary,
            tertiaryContainer: Color(UIColor.tertiarySystemFill),
            onTertiaryContainer: .primary,
            surface: Color(UIColor.secondarySystemBackground),
            surfaceContainerHighest: Color(UIColor.tertiarySystemBackground),
            onSurface: .primary,
            onSurfaceVariant: .secondary,
            error: .red
        )
    }
}

// Material color roles as 0xAARRGGBB, written by widgetPalette in shared/src/iosMain.
@available(iOS 17.0, *)
struct WidgetColors: Decodable {
    let primary: UInt32
    let onPrimary: UInt32
    let primaryContainer: UInt32
    let onPrimaryContainer: UInt32
    let secondaryContainer: UInt32
    let onSecondaryContainer: UInt32
    let tertiaryContainer: UInt32
    let onTertiaryContainer: UInt32
    let surface: UInt32
    let surfaceContainerHighest: UInt32
    let onSurface: UInt32
    let onSurfaceVariant: UInt32
    // Missing from snapshots stored before the app first runs after an update.
    let error: UInt32?

    var theme: WidgetTheme {
        WidgetTheme(
            primary: Color(argb: primary),
            onPrimary: Color(argb: onPrimary),
            primaryContainer: Color(argb: primaryContainer),
            onPrimaryContainer: Color(argb: onPrimaryContainer),
            secondaryContainer: Color(argb: secondaryContainer),
            onSecondaryContainer: Color(argb: onSecondaryContainer),
            tertiaryContainer: Color(argb: tertiaryContainer),
            onTertiaryContainer: Color(argb: onTertiaryContainer),
            surface: Color(argb: surface),
            surfaceContainerHighest: Color(argb: surfaceContainerHighest),
            onSurface: Color(argb: onSurface),
            onSurfaceVariant: Color(argb: onSurfaceVariant),
            error: error.map { Color(argb: $0) } ?? .red
        )
    }
}

@available(iOS 17.0, *)
struct WidgetPalette: Decodable {
    let light: WidgetColors
    let dark: WidgetColors

    func theme(_ scheme: ColorScheme) -> WidgetTheme {
        (scheme == .dark ? dark : light).theme
    }
}

@available(iOS 17.0, *)
extension Color {
    init(argb: UInt32) {
        self.init(
            .sRGB,
            red: Double((argb >> 16) & 0xFF) / 255,
            green: Double((argb >> 8) & 0xFF) / 255,
            blue: Double(argb & 0xFF) / 255,
            opacity: Double((argb >> 24) & 0xFF) / 255
        )
    }
}

// Written by IosNowPlayingWidget in shared/src/iosMain.
@available(iOS 17.0, *)
struct NowPlayingSnapshot: Decodable {
    let title: String?
    let artists: String?
    let isPlaying: Bool
    let positionMs: Double
    let durationMs: Double
    let rate: Double
    let updatedAtMs: Double
    let canPlayPause: Bool
    let canSkipNext: Bool
    let canSkipPrevious: Bool
    let canLike: Bool?
    let isLiked: Bool?
    let canShuffle: Bool?
    let isShuffled: Bool?
    let canRepeat: Bool?
    let repeatMode: String?
    let artwork: String?
    let palette: WidgetPalette?

    static func load() -> NowPlayingSnapshot? {
        WidgetStore.decode(NowPlayingSnapshot.self, forKey: "MetrolistWidgetSnapshot")
    }

    var hasSong: Bool { canLike ?? (title != nil) }

    // Wall-clock span of the track while it advances; nil when paused, buffering or past its end.
    var playingInterval: ClosedRange<Date>? {
        guard rate > 0, durationMs > 0 else { return nil }
        let start = Date(timeIntervalSince1970: (updatedAtMs - positionMs / rate) / 1_000)
        let end = start.addingTimeInterval(durationMs / rate / 1_000)
        return end > Date() ? start...end : nil
    }

    // Past its projected end the app was killed or suspended, so the stored play state is stale.
    var showsPlaying: Bool { isPlaying && !(rate > 0 && durationMs > 0 && playingInterval == nil) }

    var progress: Double {
        guard durationMs > 0 else { return 0 }
        return rate > 0 ? 1 : min(max(positionMs / durationMs, 0), 1)
    }

    func progress(at date: Date) -> Double {
        guard let interval = playingInterval else { return progress }
        let elapsed = date.timeIntervalSince(interval.lowerBound) / interval.upperBound.timeIntervalSince(interval.lowerBound)
        return min(max(elapsed, 0), 1)
    }
}

/// The buttons of one widget for each size, and the details it hides.
@available(iOS 17.0, *)
struct WidgetLayout: Decodable {
    let small: [[String]]
    let medium: [[String]]
    let large: [[String]]
    let hidden: [String]
    let cookieArtwork: Bool?

    func groups(_ family: WidgetFamily) -> [[PlaybackCommand]] {
        let groups = switch family {
        case .systemMedium: medium
        case .systemLarge: large
        default: small
        }
        return groups.map { $0.compactMap(PlaybackCommand.init(control:)) }
    }

    var showsArtwork: Bool { !hidden.contains("ARTWORK") }
    var showsArtist: Bool { !hidden.contains("ARTIST") }
    var showsProgress: Bool { !hidden.contains("PROGRESS") }
    var showsTimes: Bool { showsProgress && !hidden.contains("TIMES") }

    fileprivate init(_ groups: [[String]], compact: [[String]]? = nil, hidden: [String] = []) {
        small = compact ?? groups
        medium = groups
        large = groups
        self.hidden = hidden
        cookieArtwork = nil
    }
}

// Written by IosWidgetLayouts in shared/src/iosMain; the defaults apply until the app has run once.
@available(iOS 17.0, *)
struct WidgetLayouts: Decodable {
    let music: WidgetLayout
    // Missing from layouts stored before the app first runs after an update.
    private let storedMiniPlayer: WidgetLayout?
    let expressive: WidgetLayout
    let turntable: WidgetLayout
    let playlists: WidgetLayout

    enum CodingKeys: String, CodingKey {
        case music = "MUSIC"
        case storedMiniPlayer = "MINI_PLAYER"
        case expressive = "EXPRESSIVE"
        case turntable = "TURNTABLE"
        case playlists = "PLAYLISTS"
    }

    private static let initial = WidgetLayouts(
        music: WidgetLayout([["PREVIOUS"], ["PLAY_PAUSE"], ["NEXT"], ["LIKE"]], compact: [["PREVIOUS"], ["PLAY_PAUSE"], ["NEXT"]]),
        storedMiniPlayer: nil,
        expressive: WidgetLayout([["PREVIOUS"], ["NEXT"]]),
        turntable: WidgetLayout([["PREVIOUS", "NEXT"], ["PLAY_PAUSE"], ["LIKE"], []]),
        playlists: WidgetLayout([["PREVIOUS"], ["PLAY_PAUSE"], ["NEXT"]], compact: [["PLAY_PAUSE"]])
    )

    var miniPlayer: WidgetLayout {
        storedMiniPlayer ?? WidgetLayout([["PREVIOUS"], ["PLAY_PAUSE"], ["NEXT"]], hidden: ["PROGRESS"])
    }

    static func load() -> WidgetLayouts {
        WidgetStore.decode(WidgetLayouts.self, forKey: "MetrolistWidgetLayouts") ?? initial
    }
}

/// Passes the widget family on, so the same views also work in the app, where WidgetKit does not set it.
@available(iOS 17.0, *)
struct WidgetFamilyReader<Content: View>: View {
    @Environment(\.widgetFamily) private var family
    @ViewBuilder let content: (WidgetFamily) -> Content

    var body: some View { content(family) }
}

@available(iOS 17.0, *)
struct NowPlayingEntry: TimelineEntry {
    let date = Date()
    let snapshot: NowPlayingSnapshot?
    let labels: WidgetLabels?
    let layouts: WidgetLayouts
}

@available(iOS 17.0, *)
struct NowPlayingProvider: TimelineProvider {
    func placeholder(in context: Context) -> NowPlayingEntry {
        NowPlayingEntry(snapshot: nil, labels: nil, layouts: .load())
    }

    func getSnapshot(in context: Context, completion: @escaping (NowPlayingEntry) -> Void) {
        completion(NowPlayingEntry(snapshot: .load(), labels: .load(), layouts: .load()))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<NowPlayingEntry>) -> Void) {
        let entry = NowPlayingEntry(snapshot: .load(), labels: .load(), layouts: .load())
        // The app reloads on every change; re-read at track end in case it was suspended meanwhile.
        let policy = entry.snapshot?.playingInterval.map { TimelineReloadPolicy.after($0.upperBound) } ?? .never
        completion(Timeline(entries: [entry], policy: policy))
    }
}

/// A Material "cookie": a circle with `lobes` rounded scallops, like MaterialShapes.Cookie9Sided and Cookie12Sided.
@available(iOS 17.0, *)
struct CookieShape: Shape {
    var lobes: Int
    var depth: CGFloat = 0.1

    func path(in rect: CGRect) -> Path {
        let center = CGPoint(x: rect.midX, y: rect.midY)
        let radius = min(rect.width, rect.height) / 2
        let steps = max(lobes, 1) * 16
        var path = Path()
        for step in 0...steps {
            let angle = Double(step) / Double(steps) * 2 * Double.pi - Double.pi / 2
            let scale = 1 - depth / 2 + depth / 2 * CGFloat(cos(Double(lobes) * angle))
            let point = CGPoint(
                x: center.x + radius * scale * CGFloat(cos(angle)),
                y: center.y + radius * scale * CGFloat(sin(angle))
            )
            if step == 0 {
                path.move(to: point)
            } else {
                path.addLine(to: point)
            }
        }
        path.closeSubpath()
        return path
    }
}

/// The background of one button in a Material connected button group: full outer corners, small inner corners and a 2pt gap.
@available(iOS 17.0, *)
struct WidgetSegment: Shape {
    private let isFirst: Bool
    private let isLast: Bool
    /// A selected button in a connected group is fully round.
    private var isSelected = false

    /// Nil for a button that stands alone.
    init?(_ command: PlaybackCommand, in group: [PlaybackCommand]) {
        guard group.count > 1 else { return nil }
        isFirst = command == group.first
        isLast = command == group.last
    }

    func selected(_ isSelected: Bool) -> WidgetSegment {
        var segment = self
        segment.isSelected = isSelected
        return segment
    }

    func path(in rect: CGRect) -> Path {
        // The gap comes out of the buttons, so a group is as wide as the same buttons without one.
        let leading: CGFloat = isFirst ? 0 : 1
        let trailing: CGFloat = isLast ? 0 : 1
        let frame = CGRect(x: rect.minX + leading, y: rect.minY, width: max(0, rect.width - leading - trailing), height: rect.height)
        let outer = min(frame.width, frame.height) / 2
        let inner = isSelected ? outer : outer / 3
        let start = isFirst ? outer : inner
        let end = isLast ? outer : inner
        return UnevenRoundedRectangle(
            topLeadingRadius: start,
            bottomLeadingRadius: start,
            bottomTrailingRadius: end,
            topTrailingRadius: end
        ).path(in: frame)
    }
}

/// Stored artwork filling the offered frame, or a themed note when there is none.
@available(iOS 17.0, *)
struct ArtworkView: View {
    let name: String?
    let theme: WidgetTheme
    var symbol = "music.note"

    var body: some View {
        // Color.clear takes the offered size, so a filled image cannot grow the frame its caller clips.
        Color.clear
            .overlay {
                if let image = WidgetStore.image(name) {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                } else {
                    GeometryReader { proxy in
                        ZStack {
                            theme.primaryContainer
                            Image(systemName: symbol)
                                .font(.system(size: min(proxy.size.width, proxy.size.height) * 0.4, weight: .semibold))
                                .foregroundStyle(theme.onPrimaryContainer)
                        }
                    }
                }
            }
            .clipped()
    }
}

func formatPlaybackTime(_ milliseconds: Double) -> String {
    let seconds = max(Int(milliseconds / 1_000), 0)
    if seconds >= 3_600 {
        return String(format: "%d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
    }
    return String(format: "%d:%02d", seconds / 60, seconds % 60)
}
