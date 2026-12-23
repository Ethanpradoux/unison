package fr.lulu.unison

import fr.lulu.unison.onboarding.Onboarding
import fr.lulu.unison.onboarding.OnboardingFlow
import fr.lulu.unison.onboarding.OnboardingStart
import fr.lulu.unison.onboarding.OnboardingStep
import fr.lulu.unison.youtube.ArtistItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingTest {
    init { FileTexts.french() }

    private fun a(id: String) = ArtistItem(id, "Artiste $id", "", "")
    private fun ids(list: List<ArtistItem>) = list.map { it.browseId }

    @Test fun thePhoneIsNotCalledByItsModel() {
        assertEquals("C'est prêt, Lucas", Onboarding.doneTitle("Lucas", "Pixel 8"))
        assertEquals("C'est prêt\u00A0!", Onboarding.doneTitle("Pixel 8", "Pixel 8"))
        assertEquals("C'est prêt\u00A0!", Onboarding.doneTitle("sdk_gphone64_x86_64_with", "sdk_gphone64_x86_64_with_more"))
        assertEquals("C'est prêt\u00A0!", Onboarding.doneTitle(" ", null))
    }

    @Test fun someoneWhoAlreadyListensIsWelcomedBack() {
        assertEquals("Content de te revoir, Lucas", Onboarding.backTitle("Lucas", "Pixel 8"))
        assertEquals("Content de te revoir\u00A0!", Onboarding.backTitle("Pixel 8", "Pixel 8"))
    }

    @Test fun opensOnceForEveryoneAndALinkGoesFirst() {
        assertEquals(OnboardingStart.OPEN, Onboarding.start(done = false, openedByLink = false))
        assertEquals(OnboardingStart.LATER, Onboarding.start(done = false, openedByLink = true))
        assertEquals(OnboardingStart.NEVER, Onboarding.start(done = true, openedByLink = false))
        assertEquals(OnboardingStart.NEVER, Onboarding.start(done = true, openedByLink = true))
    }

    @Test fun aUsedAppOnlyAsksWhatItDoesNotKnow() {
        assertEquals(OnboardingFlow.FULL, Onboarding.flowFor(libraryEmpty = true, needsTaste = true))
        assertEquals(OnboardingFlow.RETURNING, Onboarding.flowFor(libraryEmpty = false, needsTaste = false))
        assertEquals(OnboardingFlow.RETURNING_ARTISTS, Onboarding.flowFor(libraryEmpty = false, needsTaste = true))
        for (flow in listOf(OnboardingFlow.RETURNING, OnboardingFlow.RETURNING_ARTISTS)) {
            assertTrue(flow.returning)
            assertFalse(OnboardingStep.PROFILE in flow.steps(false) || OnboardingStep.IMPORT in flow.steps(false))
        }
        // Le lecteur se choisit partout, sauf depuis la carte de l'accueil.
        for (flow in OnboardingFlow.entries) {
            assertEquals(flow != OnboardingFlow.SHORT, OnboardingStep.PLAYER in flow.steps(false))
            assertEquals(flow.steps(false).sorted(), flow.steps(false))
        }
    }

    @Test fun oneSourceOfTasteIsEnough() {
        assertTrue(Onboarding.needsTaste(followed = 2, history = 4, favorites = 2))
        assertFalse(Onboarding.needsTaste(followed = 3, history = 0, favorites = 0))
        assertFalse(Onboarding.needsTaste(followed = 0, history = 5, favorites = 0))
        assertFalse(Onboarding.needsTaste(followed = 0, history = 0, favorites = 3))
    }

    @Test fun startersAreKnownInSeveralCountries() {
        val world = listOf(listOf(a("us"), a("star"), a("duo")), listOf(a("star"), a("de")), listOf(a("duo"), a("star")))
        // « us » et « de » ne sont connus que chez eux.
        assertEquals(listOf("star", "duo"), ids(Onboarding.starters(emptyList(), world)))
    }

    @Test fun oneStarterInFourIsLocal() {
        val stars = (1..6).map { a("s$it") }
        val local = listOf(a("s1"), a("fr1"), a("fr2"), a("fr3"))
        assertEquals(listOf("s1", "s2", "s3", "fr1", "s4", "s5", "s6", "fr2", "fr3"), ids(Onboarding.starters(local, listOf(stars, stars))))
        // Sans les autres pays, le classement local suffit.
        assertEquals(ids(local), ids(Onboarding.starters(local, listOf(emptyList(), emptyList()))))
    }

    @Test fun firstImportedArtistsAreChecked() {
        val imported = (1..12).map { a("i$it") }
        assertEquals(ids(imported.take(6)), ids(Onboarding.precheck(imported, emptySet(), emptySet(), emptySet())))
        // Décoché à la main : il ne revient pas, et le septième ne prend pas sa place.
        val six = ids(imported.take(6)).toSet()
        assertEquals(emptyList<String>(), ids(Onboarding.precheck(imported, six - "i2", six, setOf("i2"))))
        // L'import avance et l'ordre change : jamais plus de six cochés d'office.
        assertEquals(listOf("n1"), ids(Onboarding.precheck(listOf(a("n1"), a("n2")) + imported, emptySet(), (1..5).map { "i$it" }.toSet(), emptySet())))
    }

    @Test fun similarArtistsFollowThePickedOne() {
        val grid = listOf(a("1"), a("2"), a("3"))
        val out = Onboarding.insertSimilar(grid, "2", listOf(a("3"), a("8"), a("8"), a("9"), a("10")))
        assertEquals(listOf("1", "2", "8", "9", "3"), ids(out))
    }

    @Test fun similarArtistsSkipFollowedOnesAndUnknownPicks() {
        val grid = listOf(a("1"))
        assertEquals(listOf("1", "9"), ids(Onboarding.insertSimilar(grid, "1", listOf(a("8"), a("9")), exclude = setOf("8"))))
        assertEquals(grid, Onboarding.insertSimilar(grid, "absent", listOf(a("8"))))
    }

    @Test fun `la version FOSS s'annonce juste après la bienvenue`() {
        OnboardingFlow.entries.forEach { flow ->
            val steps = flow.steps(true)
            if (flow == OnboardingFlow.SHORT) assertEquals(flow.steps(false), steps)
            else assertEquals(listOf(OnboardingStep.WELCOME, OnboardingStep.FOSS, OnboardingStep.UPDATES), steps.take(3))
        }
    }
}
