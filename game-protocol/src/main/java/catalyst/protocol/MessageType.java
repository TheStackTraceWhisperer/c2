package catalyst.protocol;

public final class MessageType {
  // Gateway Control Plane (1 - 49)
  public static final short CTRL_SET_AUTH_STATE = 1;
  public static final short CTRL_SET_CHARACTER = 2;
  public static final short CTRL_SET_WORLD = 3;
  public static final short CTRL_SET_ZONE = 4;
  public static final short CTRL_ZONE_TRANSFER_REQUEST = 5;
  public static final short CTRL_ZONE_TRANSFER_ABORTED = 6;
  public static final short CTRL_ZONE_TRANSFER_FAILED = 7;

  // Diagnostics / System (50 - 99)
  public static final short PING = 50;
  public static final short PONG = 51;
  public static final short GATEWAY_ERROR_RESPONSE = 52;
  public static final short SESSION_DISCONNECTED = 99;

  // Auth / Login Service (100 - 199)
  public static final short LOGIN_REQUEST = 100;
  public static final short LOGIN_RESPONSE = 101;
  public static final short RECONNECT_REQUEST = 102;
  public static final short RECONNECT_RESPONSE = 103;
  public static final short TOKEN_REFRESH_REQUEST = 104;
  public static final short TOKEN_REFRESH_RESPONSE = 105;

  // Lobby Service (200 - 299)
  public static final short CHARACTER_LIST_REQUEST = 200;
  public static final short CHARACTER_LIST_RESPONSE = 201;
  public static final short CHARACTER_SUMMARY = 202;
  public static final short SELECT_CHARACTER_REQUEST = 203;
  public static final short SELECT_CHARACTER_RESPONSE = 204;
  public static final short CREATE_CHARACTER_REQUEST = 205;
  public static final short CREATE_CHARACTER_RESPONSE = 206;

  // World Service / Realm Orchestration (300 - 399)
  public static final short JOIN_WORLD_REQUEST = 300;
  public static final short JOIN_WORLD_RESPONSE = 301;
  public static final short ZONE_TRANSFER_NOTIFICATION = 302;
  public static final short ZONE_TRANSFER_REJECTED = 303;
  public static final short WORLD_WARP_REQUEST = 304;

  // Zone Service / Authoritative Simulation (400 - 499)
  public static final short PLAYER_MOVEMENT_REQUEST = 400;
  public static final short PLAYER_MOVEMENT_RESPONSE = 401;
  public static final short ENTITY_SPAWN_RECORD = 402;
  public static final short ENTITY_MOVEMENT_UPDATE = 403;
  public static final short ZONE_STATE_DELTA_BROADCAST = 404;

  private MessageType() {}
}