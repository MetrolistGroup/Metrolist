import SwiftUI
import WidgetKit

// Kept apart from the views, which the app also compiles for its widget previews.
@main
struct MetrolistWidgets: WidgetBundle {
    var body: some Widget {
        MusicPlayerWidget()
        MiniPlayerWidget()
        ExpressivePlayerWidget()
        TurntableWidget()
        PlaylistsWidget()
        RecognizerWidget()
    }
}
