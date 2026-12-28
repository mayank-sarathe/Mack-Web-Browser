package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** A file field that is never answered stays dead: every way through the flow has to answer exactly once. */
class UploadFlowTest {
    private class Ports : UploadPorts {
        var wanted = true; var camera = true; var allowed = true; var opens = true; var picks = true
        var captured: ((String?) -> Boolean)? = null; var picked: ((List<String>?) -> Unit)? = null
        var choose: ((UploadOption) -> Unit)? = null; var dismiss: (() -> Unit)? = null
        var pickedTypes: List<String>? = null; var kind: CaptureKind? = null
        val notes = ArrayList<String>()
        var holds = false; var later: (() -> Unit)? = null
        override fun keepUntilUnlocked(give: () -> Unit): Boolean { if (holds) later = give; return holds }
        override fun stillWanted() = wanted
        override fun hasCamera() = camera
        override fun askCamera(done: (Boolean) -> Unit) = done(allowed)
        override fun capture(kind: CaptureKind, done: (String?) -> Boolean): Boolean { this.kind = kind; if (opens) captured = done; return opens }
        override fun pick(mimes: List<String>, multiple: Boolean, done: (List<String>?) -> Unit) { if (!picks) throw IllegalStateException(); pickedTypes = mimes; picked = done }
        override fun showOptions(options: List<UploadOption>, onPick: (UploadOption) -> Unit, onDismiss: () -> Unit) { choose = onPick; dismiss = onDismiss }
        override fun note(text: String) { notes += text }
    }

    private val answers = ArrayList<List<String>?>()
    private val ports = Ports()
    private val flow = UploadFlow()
    private fun start(accept: String, capture: Boolean = false) = flow.start(UploadPlan.of(listOf(accept), capture, false), ports) { answers += it }

    @Test fun aPickedFileIsPassedOn() {
        start("application/pdf"); ports.picked!!(listOf("content://a/1")); ports.picked!!(null)
        assertEquals(listOf(listOf("content://a/1")), answers)
    }
    @Test fun aTakenPhotoIsPassedOnOnce() {
        start("image/*", capture = true)
        assertTrue(ports.captured!!("content://mine/p.jpg"))
        assertFalse(ports.captured!!(null))
        assertEquals(listOf(listOf("content://mine/p.jpg")), answers)
    }
    @Test fun leavingTheCameraAnswersNothing() { start("video/*", capture = true); assertEquals(CaptureKind.VIDEO, ports.kind); assertFalse(ports.captured!!(null)); assertEquals(listOf<List<String>?>(null), answers) }
    @Test fun dismissingTheSheetAnswersNothing() { start("image/*"); ports.dismiss!!(); ports.dismiss!!(); assertEquals(listOf<List<String>?>(null), answers) }
    @Test fun aChoiceAndThenTheSheetClosingAnswersOnce() {
        start("image/*"); ports.choose!!(UploadOption.CHOOSE_FILE); ports.picked!!(listOf("content://a/1")); ports.dismiss!!()
        assertEquals(listOf(listOf("content://a/1")), answers)
    }
    @Test fun aRefusedPermissionLeadsToThePickerAndSaysWhy() {
        ports.allowed = false; start("image/*", capture = true)
        assertEquals(listOf(UploadFlow.NO_PERMISSION), ports.notes); assertEquals(listOf("image/*"), ports.pickedTypes); assertNull(ports.kind)
        ports.picked!!(null); assertEquals(listOf<List<String>?>(null), answers)
    }
    @Test fun noCameraAppLeadsToThePicker() {
        ports.opens = false; start("image/*"); ports.choose!!(UploadOption.TAKE_PHOTO)
        assertEquals(listOf(UploadFlow.NO_CAMERA_APP), ports.notes); ports.picked!!(listOf("content://a/2"))
        assertEquals(listOf(listOf("content://a/2")), answers)
    }
    @Test fun noCameraAtAllGoesStraightToThePicker() { ports.camera = false; start("image/*", capture = true); assertNotNull(ports.picked); assertNull(ports.choose) }
    @Test fun aPickerThatCannotOpenStillAnswers() { ports.picks = false; start("application/pdf"); assertEquals(listOf<List<String>?>(null), answers) }
    @Test fun aTabThatMayNotAskGetsNothing() { ports.wanted = false; start("image/*", capture = true); assertNull(ports.kind); assertEquals(listOf<List<String>?>(null), answers) }
    @Test fun aPhotoForATabLockedMeanwhileIsNotHandedOver() {
        start("image/*", capture = true); ports.wanted = false
        assertFalse(ports.captured!!("content://mine/p.jpg")); assertEquals(listOf<List<String>?>(null), answers)
    }
    @Test fun aSecondRequestEndsTheFirst() {
        start("image/*", capture = true); val first = ports.captured!!
        start("application/pdf")
        assertFalse(first("content://mine/late.jpg"))
        ports.picked!!(listOf("content://a/3"))
        assertEquals(listOf(null, listOf("content://a/3")), answers)
    }

    private fun files(test: (UploadFiles, File) -> Unit) {
        val root = Files.createTempDirectory("uploads").toFile()
        try { test(UploadFiles(root), root) } finally { root.deleteRecursively() }
    }
    private fun File.written() = apply { writeText("x") }

    @Test fun capturedFilesStayInTheirFolderWithNamesOfTheirOwn() = files { f, root ->
        val a = f.create(1, false, CaptureKind.PHOTO, 5); val b = f.create(1, false, CaptureKind.PHOTO, 5)
        assertNotEquals(a, b); assertEquals("jpg", a.extension); assertTrue(a.canonicalPath.startsWith(root.canonicalPath))
    }
    @Test fun aClosedTabsFilesGo() = files { f, _ ->
        val kept = f.create(1, false, CaptureKind.PHOTO, 1).written(); val gone = f.create(2, false, CaptureKind.VIDEO, 1).written()
        val private = f.create(3, true, CaptureKind.PHOTO, 2).written()
        f.dropClosed(setOf(1), includePrivate = false)
        assertTrue(kept.exists()); assertFalse(gone.exists()); assertTrue("held by the lock, maybe", private.exists())
        f.dropClosed(setOf(1), includePrivate = true)
        assertFalse(private.exists())
    }
    @Test fun privateFilesGoWithThePrivateSessionAndAllAtAStart() = files { f, root ->
        val normal = f.create(1, false, CaptureKind.PHOTO, 1).written(); val private = f.create(2, true, CaptureKind.PHOTO, 1).written()
        f.clearPrivate(); assertFalse(private.exists()); assertTrue(normal.exists())
        f.clear(); assertFalse(root.exists())
    }

    private fun lockDuringCamera(holds: Boolean): Pair<Boolean, (() -> Unit)?> {
        start("video/*", capture = true)
        ports.wanted = false; ports.holds = holds
        val kept = ports.captured!!("content://mine/v.mp4")
        return kept to ports.later
    }
    @Test fun aRecordingForATabTheLockHoldsIsKeptAndHandedOverLater() {
        val (kept, give) = lockDuringCamera(holds = true)
        assertTrue("the file must not be deleted", kept)
        assertTrue("nothing reaches the page while it is locked", answers.isEmpty())
        assertEquals(listOf(UploadFlow.KEPT_VIDEO), ports.notes)
        ports.wanted = true
        start("application/pdf"); ports.picked!!(null) // another field meanwhile does not end the waiting one
        assertEquals(listOf<List<String>?>(null), answers)
        val hand = give!!
        hand(); hand()
        assertEquals(listOf(null, listOf("content://mine/v.mp4")), answers)
    }
    @Test fun aTabThatCannotBeHandedTheFileLaterGetsNothingAndTheFileGoes() {
        val (kept, _) = lockDuringCamera(holds = false)
        assertFalse(kept); assertEquals(listOf<List<String>?>(null), answers)
    }
    @Test fun messagesFitTwoLines() {
        for (text in listOf(UploadFlow.KEPT_PHOTO, UploadFlow.KEPT_VIDEO, UploadFlow.LOST)) assertTrue(text, text.length <= 60)
    }

    @Test fun aClosedTabsFilesGoAtOnce() = files { f, _ ->
        val mine = f.create(1, true, CaptureKind.VIDEO, 1).written(); val also = f.create(1, false, CaptureKind.PHOTO, 2).written()
        val other = f.create(2, false, CaptureKind.PHOTO, 3).written()
        f.dropTab(1)
        assertFalse(mine.exists()); assertFalse(also.exists()); assertTrue(other.exists())
    }

    private fun shared(test: (SharedImage, File) -> Unit) {
        val root = Files.createTempDirectory("shared").toFile()
        try { test(SharedImage(File(root, "s")), File(root, "s")) } finally { root.deleteRecursively() }
    }
    private fun SharedImage.put(tab: Int, private: Boolean): Pair<Int, File> {
        val id = begin(tab, private)
        return id to File(folder(id).apply { mkdirs() }, "a.png").written()
    }
    @Test fun theSharedImageGoesWithItsTabAndNoOther() = shared { s, _ ->
        val (id, file) = s.put(1, false)
        s.tabClosed(2); s.privateSessionEnded()
        assertTrue(file.exists()); assertEquals(id, s.current)
        s.tabClosed(1)
        assertFalse(file.exists()); assertNotEquals("a fetch still running is stale", id, s.current)
    }
    @Test fun theSharedImageGoesWithItsPrivateSessionOrWhenDataIsCleared() = shared { s, _ ->
        val private = s.put(1, true).second
        s.privateSessionEnded(); assertFalse(private.exists())
        val normal = s.put(1, false).second
        s.clear(); assertFalse(normal.exists())
    }
    @Test fun aWindowThatIsOnlyRebuiltLeavesANormalImage() = shared { s, _ ->
        val normal = s.put(1, false).second
        s.windowGone(closing = false); assertTrue(normal.exists())
        s.windowGone(closing = true); assertFalse(normal.exists())
        val private = s.put(1, true).second
        s.windowGone(closing = false); assertFalse(private.exists())
    }
}
