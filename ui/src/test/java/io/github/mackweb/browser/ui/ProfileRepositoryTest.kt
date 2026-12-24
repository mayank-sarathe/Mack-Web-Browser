package io.github.mackweb.browser.ui

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ProfileRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()
    private val logs = ArrayList<String>()
    private fun repo(legacy: LegacyProfiles? = null) = ProfileRepository(FileProfileStorage(File(tmp.root, "profiles.json")), tmp.root, legacy) { logs += it }
    private val ada = GoogleAccount("sub-1", "ada@example.test", "Ada Lovelace", "https://example.test/a=s96-c")

    @Test fun accountsAndActiveProfileSurviveARestart() {
        val r = repo(); val p = r.add("Work")
        assertEquals(BindResult.Bound, r.bindAccount(p.id, ada)); r.activate(p.id)
        val again = repo()
        assertEquals(ada, again.get(p.id)?.account); assertEquals(p.id, again.activeId); assertNull(again.get(ProfileRepository.DEFAULT)?.account)
    }

    @Test fun aTornWriteNeverWipesTheList() {
        val r = repo(); val p = r.add("Work"); r.bindAccount(p.id, ada); r.setColor(p.id, ProfileRepository.COLORS[2])
        File(tmp.root, "profiles.json").writeText("{\"v\":2,\"profiles\":[") // a crash mid-write left garbage
        assertNotNull(repo().get(p.id)); // the previous good copy is used
        File(tmp.root, "profiles.json").writeText("")
        assertNotNull(repo().get(p.id))
    }

    @Test fun oneGoogleAccountPerProfile() {
        val r = repo(); val a = r.add("A"); val b = r.add("B")
        assertEquals(BindResult.Bound, r.bindAccount(a.id, ada))
        val dup = r.bindAccount(b.id, ada.copy(email = "ADA@example.test"))
        assertEquals(BindResult.Duplicate("A"), dup); assertNull(r.get(b.id)?.account)
        assertEquals(b.id, r.profileForEmail("nobody@example.test")?.id ?: b.id)
        assertEquals(BindResult.Bound, r.bindAccount(a.id, ada.copy(displayName = "Ada L."))) // re-sign-in on the owner is fine
    }

    @Test fun anAccountOnlyLeavesThroughClearAccountAndTheLogNeverHoldsTheAddress() {
        val r = repo(); val p = r.add("A"); r.bindAccount(p.id, ada); r.avatarFile(p.id).writeBytes(ByteArray(300))
        r.rename(p.id, "Renamed"); r.setColor(p.id, ProfileRepository.COLORS[1]); r.activate(p.id); r.activate(ProfileRepository.DEFAULT)
        assertNotNull(r.get(p.id)?.account)
        r.clearAccount(p.id, "user signed out")
        assertNull(r.get(p.id)?.account); assertFalse(r.avatarFile(p.id).exists())
        assertTrue(logs.any { it.contains("user signed out") }); assertTrue(logs.none { it.contains("example.test") })
    }

    @Test fun oldPreferencesMigrateAndOnlyGoogleAccountsCarryOver() {
        val list = JSONArray().put(JSONObject().put("id", "default").put("n", "Personal").put("c", 1).put("a", JSONObject().put("p", "Google").put("n", "Ada").put("e", "ada@example.test")))
            .put(JSONObject().put("id", "ab12").put("n", "Old").put("c", 2).put("a", JSONObject().put("p", "Microsoft").put("n", "Sam").put("e", "sam@example.test"))).toString()
        val r = repo(LegacyProfiles(list, "ab12"))
        assertEquals("ada@example.test", r.get("default")?.account?.email); assertNull(r.get("ab12")?.account); assertEquals("ab12", r.activeId)
        assertEquals("ada@example.test", repo().get("default")?.account?.email) // and it is now in the new file
    }

    @Test fun removeRefusesPersonalAndTheLastProfileAndCleansUp() {
        val r = repo(); val p = r.add("Tmp"); r.avatarFile(p.id).writeBytes(ByteArray(10))
        assertFalse(r.remove(ProfileRepository.DEFAULT)); assertFalse(r.canRemove(ProfileRepository.DEFAULT))
        assertTrue(r.remove(p.id)); assertNull(r.get(p.id)); assertFalse(r.avatarFile(p.id).exists())
        assertEquals(1, r.all().size); assertFalse(r.remove("unknown"))
    }

    @Test fun renameValidatesAndFirstSignInNamesAnUnnamedProfile() {
        val r = repo(); val p = r.add(""); assertEquals("Profile 2", p.name)
        assertFalse(r.rename(p.id, "   ")); assertEquals("Profile 2", r.get(p.id)?.name)
        assertTrue(r.rename(p.id, "  Work  ")); assertEquals("Work", r.get(p.id)?.name)
        val q = r.add(""); r.bindAccount(q.id, ada); assertEquals("Ada Lovelace", r.get(q.id)?.name)
    }

    @Test fun guestIsNeverPersistedAsTheActiveProfile() {
        val r = repo(); r.activate(ProfileRepository.GUEST); assertTrue(r.isGuest)
        assertEquals(ProfileRepository.DEFAULT, repo().activeId)
    }

    @Test fun aSecondRepositoryOverTheSameFileSeesEveryChange() {
        val a = repo(); a.add("X"); a.add("Y")
        assertEquals(3, repo().all().size)
    }

    @Test fun leavingGuestReturnsToTheProfileItStartedFrom() {
        val r = repo(); val second = r.add("Second"); r.add("Third")
        r.activate(second.id); r.activate(ProfileRepository.GUEST)
        assertTrue(r.isGuest); assertEquals(second.id, r.leaveGuestTarget())
        r.activate(r.leaveGuestTarget()); assertEquals(second.id, r.activeId)
    }

    @Test fun leavingGuestFallsBackToTheFirstProfileWhenItWasDeleted() {
        val r = repo(); val second = r.add("Second")
        r.activate(second.id); r.activate(ProfileRepository.GUEST)
        assertTrue(r.remove(second.id))
        assertEquals(r.all().first().id, r.leaveGuestTarget())
    }

    @Test fun enteringGuestFromDefaultReturnsToDefault() {
        val r = repo(); r.activate(ProfileRepository.GUEST)
        assertEquals(ProfileRepository.DEFAULT, r.leaveGuestTarget())
    }

    @Test fun switchingBetweenProfilesAndGuestReturnsToTheProfileGuestStartedFrom() {
        val r = repo(); val p2 = r.add("Profile 2")
        r.activate(p2.id); assertEquals(p2.id, r.activeId)
        r.activate(ProfileRepository.DEFAULT); r.activate(p2.id)                        // 1-tap switching both ways
        r.activate(ProfileRepository.GUEST)
        assertTrue(r.isGuest); assertEquals(p2.id, r.leaveGuestTarget())                 // Guest returns to Profile 2
        r.activate(r.leaveGuestTarget()); assertEquals(p2.id, r.activeId); assertFalse(r.isGuest)
        r.activate(ProfileRepository.DEFAULT); assertTrue(r.remove(p2.id)); assertNull(r.get(p2.id))   // the temporary profile can be deleted again
    }

    @Test fun guestFallsBackToTheFirstProfileIfItsOriginIsDeleted() {
        val r = repo(); val p2 = r.add("Profile 2"); r.activate(p2.id); r.activate(ProfileRepository.GUEST)
        r.remove(p2.id)
        assertEquals(r.all().first().id, r.leaveGuestTarget())
    }

    @Test fun everyCatalogServiceHasABundledGlyph() {
        io.github.mackweb.browser.engine.GoogleServices.all.forEach { assertNotNull(it.id, ServiceGlyphs.paths[it.id]) }
        assertEquals(io.github.mackweb.browser.engine.GoogleServices.all.size, ServiceGlyphs.paths.size)
        val dir = java.io.File("src/main/res/drawable-nodpi")
        io.github.mackweb.browser.engine.GoogleServices.all.forEach { assertTrue("brand mark for " + it.id, java.io.File(dir, "gsvc_" + it.id + ".png").length() > 1000) }
    }
}

class DevAgentRecorderTest {
    private val js = java.io.File("src/main/res/raw/devagent.js").readText()
    @Test fun typedTextIsCapturedLiveNotOnlyOnBlur() { assertTrue(js.contains("['click', 'change', 'input']")); assertTrue(js.contains("e.type === 'input'")) }
    @Test fun passwordValuesAreNeverRecordedOrReplayed() { assertTrue(js.contains("isSecret(el) ? ''")); assertTrue(js.contains("password (not recorded)")); assertTrue(js.contains("return 'skip'")) }
    @Test fun cspCheckRunsOnceSoAnEmptyPolicyResolves() { assertTrue(js.contains("A.st.csp === undefined")) }
}
