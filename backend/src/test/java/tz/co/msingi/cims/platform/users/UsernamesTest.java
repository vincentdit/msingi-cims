package tz.co.msingi.cims.platform.users;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** b294: the username rule, firstname.lastname, and the next ones offered when it is taken. */
class UsernamesTest {

    @Test
    void firstnameDotLastnameThenMiddleInitialMiddleNameAndNumbers() {
        var c = Usernames.candidates("Asha Juma Mrisho");
        assertThat(c.subList(0, 5)).containsExactly("asha.mrisho", "asha.j.mrisho", "asha.juma.mrisho", "asha.mrisho2", "asha.mrisho3");
        assertThat(Usernames.candidates("Neema Kweka").subList(0, 2)).containsExactly("neema.kweka", "neema.kweka2");
    }

    @Test
    void titlesAccentsAndPunctuationAreLeftOut() {
        assertThat(Usernames.candidates("Dr. Émile O'Neill-Kassim").get(0)).isEqualTo("emile.oneillkassim");
        assertThat(Usernames.candidates("ABELI  AMOSI").get(0)).isEqualTo("abeli.amosi");
        assertThat(Usernames.candidates("Eng. Vincent J. Maro").subList(0, 3)).containsExactly("vincent.maro", "vincent.j.maro", "vincent.maro2");
        assertThat(Usernames.candidates("   ")).isEmpty();
    }

    @Test
    void theRuleIsSmallLettersInPartsJoinedByDots() {
        assertThat(Usernames.RULE.matcher("asha.mrisho").matches()).isTrue();
        assertThat(Usernames.RULE.matcher("asha.mrisho2").matches()).isTrue();
        assertThat(Usernames.RULE.matcher("asha").matches()).isFalse();
        assertThat(Usernames.RULE.matcher("Asha.Mrisho").matches()).isFalse();
        assertThat(Usernames.RULE.matcher("asha_mrisho").matches()).isFalse();
    }
}
