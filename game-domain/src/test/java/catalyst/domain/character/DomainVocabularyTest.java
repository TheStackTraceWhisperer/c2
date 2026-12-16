package catalyst.domain.character;

import catalyst.domain.time.WeatherType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DomainVocabularyTest {

    @Test
    @DisplayName("RaceId resolves gender, forced size, and display labels")
    void resolvesRaceMetadata() {
        assertThat(RaceId.genderFor(RaceId.HUME_MALE)).isEqualTo((short) 0);
        assertThat(RaceId.genderFor(RaceId.MITHRA)).isEqualTo((short) 1);
        assertThat(RaceId.forcedSizeFor(RaceId.TARUTARU_FEMALE)).isEqualTo(0);
        assertThat(RaceId.forcedSizeFor(RaceId.GALKA)).isEqualTo(2);
        assertThat(RaceId.forcedSizeFor(RaceId.ELVAAN_MALE)).isEqualTo(-1);
        assertThat(RaceId.toLabel(RaceId.HUME_FEMALE)).isEqualTo("Hume Female");
        assertThat(RaceId.toLabel((short) 99)).isEqualTo("Unknown");
    }

    @Test
    @DisplayName("JobId and NationId map standard FFXI labels and abbreviations")
    void resolvesJobAndNationLabels() {
        assertThat(JobId.toAbbreviation(JobId.WARRIOR)).isEqualTo("WAR");
        assertThat(JobId.toAbbreviation(JobId.RUNE_FENCER)).isEqualTo("RUN");
        assertThat(JobId.toAbbreviation(JobId.NPC)).isEqualTo("NPC");
        assertThat(JobId.toAbbreviation(JobId.NONE)).isEqualTo("NON");

        assertThat(NationId.toLabel(NationId.SAN_D_ORIA)).isEqualTo("San d'Oria");
        assertThat(NationId.toLabel(NationId.BASTOK)).isEqualTo("Bastok");
        assertThat(NationId.toLabel(NationId.WINDURST)).isEqualTo("Windurst");
        assertThat(NationId.toLabel((short) 9)).isEqualTo("Unknown");
    }

    @Test
    @DisplayName("ActorAppearance, ActorLookType, and WeatherType normalize defaults cleanly")
    void normalizesAppearanceAndWeather() {
        ActorAppearance player = ActorAppearance.forPlayer(RaceId.ELVAAN_FEMALE, 3, 1);
        assertThat(player.lookType()).isEqualTo(ActorLookType.EQUIPPED);
        assertThat(player.raceId()).isEqualTo(RaceId.ELVAAN_FEMALE);

        ActorAppearance stripped = ActorAppearance.fromRawNpcLook(
                "equipped", 1, 2, 0x1005, 0x2006, 0x3007, 0x4008, 0x5009, 0x600A, 0x700B, 0x800C,
                0, 0, 0, 0);
        assertThat(stripped.head()).isEqualTo(5);
        assertThat(stripped.feet()).isEqualTo(9);
        assertThat(stripped.ranged()).isEqualTo(12);

        ActorAppearance fallback = new ActorAppearance(null, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0);
        assertThat(fallback.lookType()).isEqualTo(ActorLookType.NONE);
        assertThat(ActorLookType.fromDbValue("STANDARD")).isEqualTo(ActorLookType.STANDARD);
        assertThat(ActorLookType.fromDbValue("invalid")).isEqualTo(ActorLookType.NONE);

        assertThat(WeatherType.fromId(4)).isEqualTo(WeatherType.RAIN);
        assertThat(WeatherType.fromId(999)).isEqualTo(WeatherType.CLEAR);
    }
}
