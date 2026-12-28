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
}
