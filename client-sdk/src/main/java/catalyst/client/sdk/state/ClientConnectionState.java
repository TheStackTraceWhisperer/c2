package catalyst.client.sdk.state;

public enum ClientConnectionState {
  DISCONNECTED,
  CONNECTING,
  RECONNECTING,
  CONNECTED,
  AUTHENTICATED,
  IN_LOBBY,
  IN_WORLD,
  IN_ZONE
}