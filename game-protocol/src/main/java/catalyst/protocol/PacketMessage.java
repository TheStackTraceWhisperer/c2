package catalyst.protocol;

public interface PacketMessage {
  short serviceId();
  short messageId();
}