package io.github.mackweb.browser.engine

import io.github.mackweb.browser.engine.UploadOption.CHOOSE_FILE
import io.github.mackweb.browser.engine.UploadOption.RECORD_VIDEO
import io.github.mackweb.browser.engine.UploadOption.TAKE_PHOTO
import org.junit.Assert.*
import org.junit.Test

class UploadPlanTest {
    private val all = listOf(TAKE_PHOTO, RECORD_VIDEO, CHOOSE_FILE)
    private fun plan(accept: String, capture: Boolean = false, multiple: Boolean = false) = UploadPlan.of(listOf(accept), capture, multiple)
    private fun options(accept: String) = (plan(accept) as UploadPlan.Sheet).options

    @Test fun whatTakesAnythingOffersEveryWay() {
        assertEquals(UploadPlan.Sheet(all, listOf("*/*"), false), UploadPlan.of(emptyList(), false, false))
        assertEquals(all, options("*/*"))
        assertEquals(all, options("image/*, video/*"))
    }
    @Test fun imagesAndVideosOfferTheirCamera() {
        assertEquals(listOf(TAKE_PHOTO, CHOOSE_FILE), options("image/*"))
        assertEquals(listOf(TAKE_PHOTO, CHOOSE_FILE), options(".JPG,.png"))
        assertEquals(listOf(TAKE_PHOTO, CHOOSE_FILE), options("image/jpeg;q=1"))
        assertEquals(listOf(RECORD_VIDEO, CHOOSE_FILE), options("video/mp4"))
    }
    @Test fun aTypeTheCameraDoesNotMakeGoesToThePicker() {
        assertEquals(UploadPlan.Picker(listOf("image/png"), false), plan("image/png"))
        assertEquals(UploadPlan.Picker(listOf("application/pdf"), true), plan(".pdf", multiple = true))
        assertEquals(UploadPlan.Picker(listOf("audio/*"), false), plan("audio/*", capture = true))
    }
    @Test fun captureOpensTheCameraAtOnceWhenThereIsOneChoice() {
        assertEquals(UploadPlan.Camera(CaptureKind.PHOTO, listOf("image/*"), false), plan("image/*", capture = true))
        assertEquals(UploadPlan.Camera(CaptureKind.VIDEO, listOf("video/*"), false), plan("video/*", capture = true))
        assertEquals(all, (plan("", capture = true) as UploadPlan.Sheet).options)
    }
    @Test fun multipleIsPassedOn() = assertTrue(plan("image/*", multiple = true).multiple)
    @Test fun anUnknownExtensionNeverHidesFiles() {
        assertEquals(UploadPlan.Picker(listOf("*/*"), false), plan(".sketch"))
        assertEquals(UploadPlan.Sheet(listOf(TAKE_PHOTO, CHOOSE_FILE), listOf("*/*"), false), plan("image/*,.sketch"))
    }
    @Test fun thePhonesTableNamesOtherExtensions() =
        assertEquals(listOf("application/vnd.test"), UploadPlan.of(listOf(".tst"), false, false) { "application/vnd.test" }.mimes)
    @Test fun whatIsNoTypeIsIgnored() {
        assertEquals(listOf("application/pdf"), plan("../../etc, <script>, a b/c, application/pdf, /, image/").mimes)
        assertEquals(listOf("*/*"), plan("nonsense").mimes)
        assertEquals(64, UploadPlan.of(List(1000) { "application/x-$it" }, false, false).mimes.size)
    }
}
