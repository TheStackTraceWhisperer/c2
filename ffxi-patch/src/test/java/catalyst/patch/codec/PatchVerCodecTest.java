package catalyst.patch.codec;

import org.junit.jupiter.api.Test;

import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

class PatchVerCodecTest {

  private static final String GAME_1116 =
      "23f1451d97e2aea05c60a225e0b9326647927c5a874e883c1d0dfcd6575a5ad8"
          + "cb8d145ac111a353ce8cb57eedfc72b16dd796f9ee8d5b8692b6fce928d7e8b7"
          + "2bf1c9219790d831582836c83f1266fc20733c53f1025143db12ee518f5ff298"
          + "697c3c1c243b4b6bb59cf87e95387ac99c183ee1107e2ba6e83ec4d496ad6dba"
          + "1431208c4175b9fb0da02135717d7a291e8029fc0a5a6cde8555e9961c829a1e"
          + "c7f4f229694dca6a9b24c7cf68af192c355691bd16ef4a6ab5be6a5245a9e04e"
          + "0158593b62c8b2c6b8c4c0032446287cdaafe5cb6897aa11591741796777348e"
          + "05cb56b2fd9dc27146d2aab584628006dfed2a2c51c2bc0ea03478708963e267"
          + "03d07810daafe3ed7c43fd8a8fd65d0967b55741dc15d367cf2efbf3d925cb5f";

  private static final String VIEWER_1116 =
      "9ee97096262464652b78c1d0abb3e3f2773300a6d551cbab34e4ff0e328cc20f"
          + "f9049e6a1277eb1f03e45a3a643c20f557ff0c5da266feca0efe4a3922c0c5d5"
          + "49a1d5379aedc89576b0f1e5c897528964739e45e804e2b48f119b619832bc01"
          + "c5d44f43184796562d6778a61ef6d4040a57a7f66ef9435fe131458449b4188f"
          + "3330f68b656011167fefec221a347e4b88035c9725d6a8be90ea243d7daf2659"
          + "f9a48cb10a239c10bf7bac2733eb23e42070839d0743bb48798692cab7d23eef"
          + "3f10477f4f45e9ce4d45eb3b66583fee3bfe32d9ace0f9d2841731d8db5cdb3e"
          + "5e843ede348429aa894e44f6ca4c399a04288bc5903e675819e07acf8cfe357d"
          + "bec04d9bebe9a9a80b5de8e9d2ca9a8b57142bbd8e0a90f0c35baa64c66b778c";

  @Test
  void readsRetailPatchVerVectors() {
    byte[] game = HexFormat.of().parseHex(GAME_1116);
    assertThat(PatchVerCodec.decode(game, PatchVerCodec.TITLE_GAME, "0"))
        .contains("30261102_0");

    byte[] viewer = HexFormat.of().parseHex(VIEWER_1116);
    assertThat(PatchVerCodec.decode(viewer, PatchVerCodec.TITLE_VIEWER, "001b1394"))
        .contains("20261022_0");

    assertThat(PatchVerCodec.decode(viewer, PatchVerCodec.TITLE_GAME, "001b1394")).isEmpty();
  }

  @Test
  void encodeDecodeRoundTripsWithFallback() {
    byte[] encoded = PatchVerCodec.encode("20261022_0", PatchVerCodec.TITLE_VIEWER);
    assertThat(encoded).hasSize(PatchVerCodec.FILE_LENGTH);
    assertThat(PatchVerCodec.decode(encoded, PatchVerCodec.TITLE_VIEWER, null))
        .contains("20261022_0");
    assertThat(PatchVerCodec.decode(encoded, PatchVerCodec.TITLE_VIEWER, "001b1394"))
        .contains("20261022_0");
    assertThat(PatchVerCodec.decode(encoded, PatchVerCodec.TITLE_GAME, null)).isEmpty();
  }
}
