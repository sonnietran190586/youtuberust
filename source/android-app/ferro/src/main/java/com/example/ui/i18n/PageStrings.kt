package com.example.ui.i18n

import androidx.compose.runtime.staticCompositionLocalOf
import com.example.core.music.RepeatMode
import com.example.core.vault.VaultNotice
import com.example.core.vault.VaultProgress

/**
 * Text for the Video, Music, Vault and Settings pages. Kept apart from [FerroStrings], whose
 * constructor is at the JVM's 255-argument limit (one more field and the class fails to load).
 */
class PageStrings(private val vi: Boolean) {
    private fun t(vi: String, en: String) = if (this.vi) vi else en

    val share get() = t("Chia sẻ", "Share")
    val eqTitle get() = t("Bộ chỉnh âm (EQ)", "Equalizer")
    val eqOwn get() = t("Chỉ áp dụng cho mục đang phát", "Only for what is playing")
    val eqForgetOwn get() = t("Bỏ riêng", "Remove")
    val eqUseForAll get() = t("Dùng cho tất cả", "Use for all")
    val eqCustom get() = t("Tuỳ chỉnh", "Custom")
    val eqTabBands get() = t("Dải tần", "Bands")
    val eqTabEffects get() = t("Hiệu ứng", "Effects")
    val fxBass get() = t("Tăng bass động", "Dynamic bass boost")
    val fxTube get() = t("Giả lập đèn", "Tube warmth")
    val fxCompressor get() = t("Nén / nới động", "Dynamics")
    val fxCompressorHint get() = t("Kéo sang trái: tiếng to nhỏ đều hơn. Kéo sang phải: đoạn mạnh nổi bật hơn.", "Left evens out loud and quiet. Right makes loud moments stand out.")
    val fxTime get() = t("Thời gian", "Time")
    val fxDetail get() = t("Độ chi tiết", "Detail")
    val fxWidening get() = t("Độ rộng stereo", "Stereo width")
    val fxReverb get() = t("Vang", "Reverb")
    val fxCrossfeed get() = t("Crossfeed cho tai nghe", "Headphone crossfeed")
    val fxDdc get() = t("Chỉnh âm theo tai nghe (DDC)", "Headphone correction (DDC)")
    val fxConvolver get() = t("Không gian (Convolver)", "Space (Convolver)")
    val fxGraphicEq get() = t("Đường EQ tự nhập", "Custom EQ curve")
    val fxGraphicEqHint get() = t("Mỗi cặp là tần số (Hz) và mức (dB), cách nhau bằng dấu ;", "Pairs of frequency (Hz) and gain (dB), separated by ;")
    val fxApply get() = t("Áp dụng", "Apply")
    val eqInactive get() = t("Âm thanh đang phát chưa đi qua EQ. Hãy phát một bài hát hoặc video rồi mở lại bảng này.", "The current audio does not pass through the equalizer. Play a song or video, then open this again.")
    val shareFailed get() = t("Không chia sẻ được tệp này", "This file can't be shared")

    val navVideo get() = "Video"
    val navEditor get() = "Studio"
    val projectsAll get() = t("Tất cả", "All")
    val projectsPhoto get() = t("Ảnh", "Photo")
    val projectsSound get() = t("Âm thanh", "Sound")
    val accounts get() = t("Tài khoản", "Accounts")
    val signedIn get() = t("Đã đăng nhập", "Signed in")
    val notSignedIn get() = t("Chưa đăng nhập", "Not signed in")
    val signIn get() = t("Đăng nhập", "Sign in")
    val signInAgain get() = t("Đăng nhập lại", "Sign in again")
    val signOut get() = t("Đăng xuất", "Sign out")
    val signInFailed get() = t("Chưa lưu được phiên đăng nhập. Hãy thử lại", "The sign-in could not be saved. Try again")
    fun experimental(name: String) = t("$name (thử nghiệm)", "$name (experimental)")
    fun accountUse(site: String) = t(
        "YoutubeRust chỉ dùng tài khoản này khi $site từ chối cho xem nếu không đăng nhập. Phiên đăng nhập nằm trong máy này và không được sao lưu.",
        "YoutubeRust uses this account only when $site refuses to show a video without one. The sign-in stays on this phone and is not backed up."
    )
    val accountRisk get() = t(
        "Trang web có thể tạm khóa hoặc khóa hẳn tài khoản dùng với ứng dụng ngoài. Nên dùng tài khoản phụ.",
        "The site may suspend or close an account that is used with other apps. A secondary account is safer."
    )
    val googlePasskeyHint get() = t(
        "Nếu Google đòi khóa truy cập (passkey), chọn \"Thử cách khác\" rồi dùng mật khẩu hoặc mã xác minh.",
        "If Google asks for a passkey, choose \"Try another way\" and use your password or a code."
    )
    val version get() = t("Phiên bản", "Version")
    val licences get() = t("Giấy phép mã nguồn", "Licences")
    val madeBy get() = t("Tác giả", "Made by")
    val updateChannel get() = t("Kênh cập nhật", "Update channel")
    val versionInUse get() = t("Đang dùng", "In use")
    val versionLatest get() = t("Mới nhất", "Latest")
    val decoder get() = t("Bộ giải mã", "Decoder")
    val processor get() = t("Bộ xử lý", "Processor")
    val activeThreads get() = t("Luồng đang chạy", "Active threads")
    val appMemory get() = t("Bộ nhớ ứng dụng", "App memory")
    val navMusic get() = t("Âm nhạc", "Music")

    val on get() = t("Bật", "On")
    val off get() = t("Tắt", "Off")
    val settingsGeneral get() = t("Chung", "General")
    val gestures get() = t("Cử chỉ toàn màn hình", "Fullscreen gestures")
    val gestureZone get() = t("Vùng cử chỉ", "Gesture area")
    val gestureBrightness get() = t("Vuốt trái chỉnh sáng", "Swipe left side for brightness")
    val gestureVolume get() = t("Vuốt phải chỉnh âm lượng", "Swipe right side for volume")
    val gestureTopSpeed get() = t("Vuốt ngang chỉnh tốc độ", "Swipe across for speed")
    val gestureStep get() = t("Mỗi bước", "Each step")
    val gestureHoldSpeed get() = t("Nhấn giữ tăng tốc", "Hold to speed up")
    val gestureHoldBase get() = t("Tốc độ khi giữ", "Speed while holding")
    val gestureHoldStep get() = t("Mỗi bước khi vuốt", "Each step when swiping")

    val allow get() = t("Cho phép", "Allow")
    val save get() = t("Lưu", "Save")
    val savedList get() = t("Danh sách", "List")
    val noList get() = t("Không có", "None")
    val newList get() = t("Danh sách mới", "New list")
    val cancel get() = t("Hủy", "Cancel")
    val delete get() = t("Xóa", "Delete")
    val editSong get() = t("Đổi thông tin", "Edit details")
    val stopAsking get() = t("Không hỏi quyền mỗi lần sửa", "Don't ask at every change")
    val songTitle get() = t("Tên bài", "Title")
    val songArtist get() = t("Ca sĩ", "Artist")
    val songAlbum get() = t("Album", "Album")
    val songFileName get() = t("Tên tệp", "File name")
    fun songEditProblem(problem: com.example.core.music.SongEditProblem) = when (problem) {
        com.example.core.music.SongEditProblem.UNSUPPORTED -> t("Loại tệp này không ghi được thông tin. Bạn vẫn có thể đổi tên tệp.", "This kind of file can't store details. You can still rename it.")
        com.example.core.music.SongEditProblem.NAME_TAKEN -> t("Đã có tệp khác trùng tên này", "Another file already has this name")
        com.example.core.music.SongEditProblem.FAILED -> t("Không sửa được. Bài hát vẫn như cũ.", "That didn't work. The song is unchanged.")
    }
    val rename get() = t("Đổi tên", "Rename")
    val back get() = t("Quay lại", "Back")
    val playSelected get() = t("Phát tệp đã chọn", "Play selected")
    fun selectedCount(n: Int) = t("Đã chọn $n", "$n selected")
    fun deleteFilesAsk(n: Int) = t("Xóa $n tệp?", if (n == 1) "Delete 1 file?" else "Delete $n files?")
    val deleteFilesNote get() = t("Tệp sẽ bị xóa khỏi máy, không thể khôi phục.", "They will be removed from this phone. This cannot be undone.")
    fun autoPlaylist(date: String) = t("Danh sách $date", "Playlist $date")
    fun playlistCreated(name: String) = t("Đã tạo playlist \"$name\"", "Created playlist \"$name\"")
    val moreShort get() = t("Thêm", "More")
    val more get() = t("Thêm lựa chọn", "More options")
    val turnOn get() = t("Bật", "Turn on")
    val notNow get() = t("Để sau", "Not now")

    fun songCount(n: Int) = t("$n bài hát", if (n == 1) "1 song" else "$n songs")
    val songs get() = t("Bài hát", "Songs")
    val artists get() = t("Ca sĩ", "Artists")
    val favourites get() = t("Yêu thích", "Favourites")
    val unknownArtist get() = t("Chưa rõ ca sĩ", "Unknown artist")
    val musicPermission get() = t("Cho phép YoutubeRust đọc nhạc trên máy để hiện bài hát ở đây.", "Let YoutubeRust read the music on this phone to list it here.")
    val noSongs get() = t("Chưa có bài hát nào trên máy", "No songs on this phone yet")
    val noFavourites get() = t("Chưa có bài yêu thích. Nhấn giữ một bài để thêm.", "No favourites yet. Press and hold a song to add it.")
    val noPlaylists get() = t("Chưa có playlist nào", "No playlists yet")
    val emptyPlaylist get() = t("Playlist trống. Nhấn giữ một bài hát rồi chọn Thêm vào playlist.", "This playlist is empty. Press and hold a song, then choose Add to playlist.")
    val newPlaylist get() = t("Tạo playlist", "New playlist")
    val addToPlaylist get() = t("Thêm vào playlist", "Add to playlist")
    val moveToRecordings get() = t("Chuyển sang Ghi âm", "Move to Recordings")
    val movedToRecordings get() = t("Đã chuyển. Tìm trong mục Ghi âm khi thêm âm thanh ở trình chỉnh sửa.", "Moved. Find it under Recordings when you add a sound in the editor.")
    fun addedTo(name: String) = t("Đã thêm vào $name", "Added to $name")
    val removeFromPlaylist get() = t("Bỏ khỏi playlist", "Remove from playlist")
    val reorder get() = t("Kéo để đổi thứ tự", "Drag to reorder")
    fun deletePlaylistAsk(name: String) = t("Xóa playlist \"$name\"?", "Delete the playlist \"$name\"?")
    val deletePlaylistNote get() = t("Các bài hát vẫn còn trên máy.", "The songs stay on this phone.")
    fun deleteSongAsk(name: String) = t("Xóa \"$name\"?", "Delete \"$name\"?")
    val deleteSongNote get() = t("Tệp sẽ bị xóa khỏi máy.", "The file will be removed from this phone.")
    val addFavourite get() = t("Thêm vào yêu thích", "Add to favourites")
    val removeFavourite get() = t("Bỏ yêu thích", "Remove from favourites")
    val pickCover get() = t("Chọn ảnh bìa từ máy", "Choose a cover from this phone")
    val removeCover get() = t("Bỏ ảnh bìa", "Remove the cover")
    val restoreCover get() = t("Về bìa mặc định", "Use the default cover")
    val onlineCovers get() = t("Tìm ảnh bìa trên mạng", "Find covers online")
    val onlineCoversAskTitle get() = t("Tự tìm ảnh bìa?", "Find covers automatically?")
    val onlineCoversAskBody get() = t(
        "Với bài chưa có bìa, YoutubeRust sẽ gửi tên bài và ca sĩ tới kho nhạc iTunes để tìm ảnh. Bạn đổi lại lúc nào cũng được trong Cài đặt.",
        "For songs without a cover, YoutubeRust sends the title and artist to the iTunes catalogue to find a picture. You can change this any time in Settings."
    )

    val play get() = t("Phát", "Play")
    val pause get() = t("Tạm dừng", "Pause")
    val playAll get() = t("Phát tất cả", "Play all")
    val shuffle get() = t("Trộn bài", "Shuffle")
    val shuffleOff get() = t("Tắt trộn bài", "Turn shuffle off")
    val previousSong get() = t("Bài trước", "Previous song")
    val nextSong get() = t("Bài sau", "Next song")
    fun repeatMode(mode: RepeatMode) = when (mode) {
        RepeatMode.OFF -> t("Không lặp lại", "Repeat off")
        RepeatMode.ALL -> t("Lặp lại tất cả", "Repeat all")
        RepeatMode.ONE -> t("Lặp lại một bài", "Repeat one")
    }

    val folders get() = t("Thư mục", "Folders")
    val vaultIntro get() = t(
        "Video trong Vault được chuyển vào kho riêng của FerroDL. Ứng dụng Ảnh và các ứng dụng khác không thấy chúng nữa.",
        "Videos in the Vault move into FerroDL's private storage. Photos and other apps no longer see them."
    )
    val vaultWarning get() = t(
        "Gỡ YoutubeRust hoặc xóa dữ liệu ứng dụng sẽ mất hết video trong Vault. Hãy đưa video ra trước.",
        "Uninstalling YoutubeRust or clearing its data deletes every video in the Vault. Take them out first."
    )
    val vaultCreate get() = t("Tạo mã Vault", "Create a Vault passcode")
    val vaultPasscode get() = t("Mã Vault (6 số)", "Vault passcode (6 digits)")
    val vaultPasscodeAgain get() = t("Nhập lại mã", "Enter it again")
    val vaultPasscodeMismatch get() = t("Hai mã không giống nhau", "The two passcodes differ")
    val vaultPasscodeNote get() = t("Mã này riêng cho Vault, không phải mật khẩu điện thoại.", "This passcode is only for the Vault, not your phone's password.")
    val vaultCurrent get() = t("Mã hiện tại hoặc mã khôi phục", "Current passcode or recovery code")
    val vaultConfirm get() = t("Xác nhận", "Confirm")
    val vaultLocked get() = t("Vault đang khoá", "The Vault is locked")
    val vaultWrong get() = t("Mã không đúng", "Wrong passcode")
    fun vaultWait(seconds: Long): String {
        val left = if (seconds < 60) t("$seconds giây", "$seconds seconds") else "%d:%02d".format(seconds / 60, seconds % 60)
        return t("Sai nhiều lần. Thử lại sau $left", "Too many tries. Try again in $left")
    }
    val vaultUseFingerprint get() = t("Mở bằng vân tay", "Unlock with fingerprint")
    val vaultForgot get() = t("Quên mã? Dùng mã khôi phục", "Forgot it? Use the recovery code")
    val vaultRecovery get() = t("Mã khôi phục", "Recovery code")
    val vaultRecoveryNote get() = t(
        "Chép mã này ra giấy và cất đi. Nó mở được Vault khi bạn quên mã, và chỉ hiện một lần.",
        "Write this down and keep it safe. It opens the Vault if you forget the passcode, and is shown only once."
    )
    val vaultRecoverySaved get() = t("Tôi đã chép lại", "I wrote it down")
    val vaultUnlock get() = t("Mở khoá", "Unlock")
    val vaultChangePasscode get() = t("Đổi mã", "Change passcode")
    val vaultRemovePasscode get() = t("Bỏ mã Vault", "Remove passcode")
    val vaultRemovePasscodeNote get() = t(
        "Vault sẽ mở ngay, không hỏi mã hay vân tay. Video vẫn ẩn khỏi các ứng dụng khác, nhưng ai cầm điện thoại đang mở khoá đều xem được.",
        "The Vault will open without a passcode or fingerprint. Videos stay hidden from other apps, but anyone holding your unlocked phone can watch them."
    )
    val vaultAdd get() = t("Thêm video", "Add videos")
    fun vaultMoveIn(n: Int) = t("Đưa vào Vault ($n)", "Move to Vault ($n)")
    fun vaultMoveOut(n: Int) = t("Đưa ra khỏi Vault ($n)", "Take out of Vault ($n)")
    fun vaultMoveOutTogether(n: Int) = t("Đưa hết ra thư mục Ferro Vault ($n)", "Take all out to Ferro Vault folder ($n)")
    fun videoCount(n: Int) = t("$n video", if (n == 1) "1 video" else "$n videos")
    val vaultSelectAll get() = t("Chọn tất cả", "Select all")
    val vaultSelectNone get() = t("Bỏ chọn", "Clear selection")
    val vaultEmpty get() = t("Vault chưa có video nào", "The Vault is empty")
    fun vaultMoving(p: VaultProgress) = t(
        if (p.movingIn) "Đang đưa vào ${p.done + 1}/${p.total}" else "Đang đưa ra ${p.done + 1}/${p.total}",
        if (p.movingIn) "Moving in ${p.done + 1}/${p.total}" else "Taking out ${p.done + 1}/${p.total}"
    )
    val portrait get() = t("Màn hình dọc", "Portrait")
    val landscape get() = t("Màn hình ngang", "Landscape")
    val qualityDefault get() = t("Mặc định", "Default")
    val backgroundPlay get() = t("Phát nền", "Background play")
    val switchedOn get() = t("Bật", "On")
    val switchedOff get() = t("Tắt", "Off")
    val backgroundPlaySwitch get() = t("Phát tiếp khi tắt màn hình", "Keep playing with the screen off")
    val backgroundSaveMode get() = t("Tiết kiệm pin", "Save battery")
    val backgroundSaveNote get() = t(
        "Dùng pin: sau 1 phút tắt hình, chỉ còn tiếng. Đang sạc: vẫn tải hình để mở lại là có ngay.",
        "On battery the picture stops after 1 minute and the sound goes on. While charging the picture stays loaded, ready when you return."
    )
    val streamQuality get() = t("Chất lượng xem mặc định", "Default playback quality")
    val powerMode get() = t("Hiệu ứng và pin", "Effects and battery")
    val powerAuto get() = t("Tự động", "Auto")
    val powerFull get() = t("Đầy đủ", "Full")
    val powerSave get() = t("Tiết kiệm", "Saver")
    val powerAutoHint get() = t("Đầy đủ khi cắm sạc, tiết kiệm khi rút sạc.", "Full while plugged in, saves on battery.")
    val powerFullHint get() = t("Chuyển động mượt nhất, đủ hiệu ứng. Hao pin hơn.", "Smoothest motion, every effect. Uses more battery.")
    val powerSaveHint get() = t("Chuyển động ít khung hình hơn, viền sáng là ảnh tĩnh, tắt hiệu ứng video.", "Fewer frames in motion, a still glow, no video effect.")
    val videoEffect get() = t("Hiệu ứng video", "Video effect")
    val fxEnhanceLow get() = t("Tăng cường · Nhẹ", "Enhance · Low")
    val fxEnhanceMedium get() = t("Tăng cường · Vừa", "Enhance · Medium")
    val fxEnhanceHigh get() = t("Tăng cường · Mạnh", "Enhance · High")
    val fxVivid get() = t("Màu rực rỡ", "Vivid colors")
    val fxSharpen get() = t("Tăng nét", "Sharpen")
    val qualityAuto get() = t("Tự động", "Auto")
    val qualityHighest get() = t("Cao nhất", "Highest")
    val description get() = t("Mô tả", "Description")
    val downloadFileName get() = t("Tên tệp tải về", "Download file name")
    val restoreFileName get() = t("Khôi phục tên tệp", "Restore file name")
    val watch get() = t("Xem", "Watch")
    val download get() = t("Tải về", "Download")
    val renameDisplayTitle get() = t("Đổi tên hiển thị", "Rename")
    val renameDisplayBody get() = t("Cập nhật tên hiển thị của video trong thư viện YoutubeRust.", "Changes the name shown in the YoutubeRust library.")
    val newVideoName get() = t("Tên video mới", "New video name")
    val deleteVideoAsk get() = t("Xóa video?", "Delete video?")
    val deleteUnsupported get() = t("Chưa hỗ trợ xóa tệp trực tiếp tại màn hình này.", "Deleting this file is not supported here.")
    val edit get() = t("Sửa", "Edit")
    val timerDone get() = t("Hết", "End")
    val minuteMark get() = t("p", "m")
    val editInfo get() = t("Sửa thông tin", "Edit info")
    val rotate get() = t("Xoay", "Rotate")
    val editVideo get() = t("Chỉnh sửa", "Edit")
    val editVideoInfo get() = t("Sửa thông tin video", "Edit video info")
    val titleField get() = t("Tiêu đề", "Title")
    val authorField get() = t("Kênh / Tác giả", "Channel / Author")
    val coverUrlField get() = t("Liên kết ảnh bìa", "Cover image link")
    val saveChanges get() = t("Lưu thay đổi", "Save changes")
    val blackBarsOn get() = t("Đang bật ẩn viền đen", "Black bar hiding on")
    val blackBarsOff get() = t("Đang tắt ẩn viền đen", "Black bar hiding off")
    val sleepTimer get() = t("Hẹn giờ tắt", "Sleep timer")
    val quality get() = t("Chất lượng", "Quality")
    val pictureQuality get() = t("Chất lượng hình khi tải", "Download video quality")
    val soundQuality get() = t("Chất lượng tiếng khi tải", "Download audio quality")
    val playbackSpeed get() = t("Tốc độ phát", "Playback speed")
    val frameMode get() = t("Chế độ khung", "Frame mode")
    val endOfThisVideo get() = t("Hết video này", "End of this video")
    fun minutes(n: Long) = t("$n phút", "$n min")
    val sleepAtEnd get() = t("Tự tạm dừng và tắt màn hình khi hết video", "Pauses and turns the screen off when the video ends")
    val sleepAuto get() = t("Tự tạm dừng và tắt màn hình", "Pauses and turns the screen off")
    val sleepOff get() = t("Tắt hẹn giờ", "Turn timer off")
    val stillWatching get() = t("Bạn vẫn đang xem chứ?", "Are you still watching?")
    val dontRemind get() = t("Không cần nhắc lại", "Don't remind me again")
    val keepWatching get() = t("Tiếp tục xem", "Keep watching")
    val all get() = t("Tất cả", "All")
    val unsave get() = t("Bỏ lưu", "Remove from saved")
    val editLinkInfo get() = t("Sửa thông tin liên kết", "Edit link info")
    val frameBack get() = t("Lùi 1 khung hình", "Back one frame")
    val frameForward get() = t("Tiến 1 khung hình", "Forward one frame")
    val zoomOutTimeline get() = t("Thu nhỏ timeline", "Zoom out timeline")
    val zoomInTimeline get() = t("Phóng to timeline", "Zoom in timeline")
    val cut get() = t("Cắt", "Split")
    val deleteSegment get() = t("Xóa đoạn", "Delete segment")
    val undo get() = t("Hoàn tác", "Undo")
    val exportVideo get() = t("Xuất video", "Export video")
    val close get() = t("Đóng", "Close")
    val exportMode get() = t("Cách xuất", "Export as")
    val exportOne get() = t("Xuất 1 file", "One file")
    val format get() = t("Định dạng", "Format")
    val exportName get() = t("Tên file xuất", "Output file name")
    fun renamedTo(name: String) = t("Đã đổi tên hiển thị thành \"$name\"", "Renamed to \"$name\"")
    fun deleteForever(name: String) = t("Xóa hẳn \"$name\" khỏi máy? Không thể khôi phục.", "Delete \"$name\" from this phone for good? This cannot be undone.")
    fun timeLeft(clock: String) = t("Còn $clock", "$clock left")
    fun stillWatchingBody(seconds: String) = t("Bạn đã xem liên tục 1 giờ ở chế độ toàn màn hình. Tự tạm dừng sau ${seconds}s.", "You have watched in full screen for 1 hour. Pausing in ${seconds}s.")
    fun exportCount(count: Int) = t("Xuất ($count)", "Export ($count)")
    fun exportSummary(count: Int, length: String, degrees: String) = t("$count đoạn giữ lại · $length · Xoay $degrees°", "$count clips kept · $length · Rotate $degrees°")
    fun exportEach(count: Int) = t("Xuất từng đoạn ($count file)", "Each clip ($count files)")
    fun startExport(count: Int, kind: String) = t("Bắt đầu xuất ($count file $kind)", "Export $count $kind file(s)")
    val downloadOptions get() = t("Tùy chọn tải", "Download options")
    val deleteFile get() = t("Xóa tệp", "Delete file")
    val hide get() = t("Ẩn", "Hide")
    val vaultNeedsPasscode get() = t("Hãy tạo mã Vault trước", "Create a Vault passcode first")
    fun vaultNotice(n: VaultNotice): String = when (n) {
        VaultNotice.FingerprintsChanged -> t(
            "Vân tay trong máy đã thay đổi nên mở khoá bằng vân tay đã tắt. Bật lại trong Vault nếu đó là vân tay của bạn.",
            "The phone's fingerprints changed, so fingerprint unlock was turned off. Turn it on again in the Vault if they are yours."
        )
        VaultNotice.NoSpace -> t("Máy không đủ chỗ trống để chuyển an toàn", "Not enough free space to move safely")
        is VaultNotice.MovedIn -> listOfNotNull(
            t("Đã đưa ${n.count} video vào Vault", "Moved ${n.count} videos into the Vault").takeIf { n.count > 0 },
            t("${n.failed} video vẫn ở chỗ cũ", "${n.failed} stayed where they were").takeIf { n.failed > 0 }
        ).joinToString(". ")
        is VaultNotice.MovedOut -> listOfNotNull(
            t("Đã đưa ${n.count} video ra khỏi Vault", "Took ${n.count} videos out of the Vault").takeIf { n.count > 0 },
            t("${n.inOneFolder} video nằm trong thư mục Ferro Vault", "${n.inOneFolder} are in the Ferro Vault folder").takeIf { n.inOneFolder > 0 },
            t("${n.count - n.inOneFolder} video tải bằng Ferro vẫn nằm trong Ferro", "${n.count - n.inOneFolder} downloaded by Ferro stay inside Ferro").takeIf { n.inOneFolder in 1 until n.count },
            t("${n.toFallback} video nằm ở Movies/YoutubeRust", "${n.toFallback} are in Movies/YoutubeRust").takeIf { n.toFallback > 0 },
            t("${n.failed} video chưa đưa ra được, vẫn an toàn trong Vault", "${n.failed} could not be taken out and are still safe in the Vault").takeIf { n.failed > 0 }
        ).joinToString(". ")
    }
}

fun pageStringsFor(languageCode: String) =
    PageStrings(vi = AppLanguage.fromCode(languageCode) == AppLanguage.VI)

val LocalPageStrings = staticCompositionLocalOf { PageStrings(vi = true) }
