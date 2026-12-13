package com.example.common.protocol;

@SuppressWarnings("PointlessBitwiseExpression")
public final class MovementFlags {
  public static final int IDLE = 0;
  public static final int FORWARD = 1 << 0;
  public static final int BACKWARD = 1 << 1;
  public static final int STRAFE_LEFT = 1 << 2;
  public static final int STRAFE_RIGHT = 1 << 3;
  public static final int JUMP = 1 << 4;
  public static final int FALLING = 1 << 5;
  public static final int RESTING = 1 << 6;
  public static final int ENGAGED = 1 << 7;
  public static final int WALKING = 1 << 8;
  public static final int WADING = 1 << 9;

  private MovementFlags() {}

  public static boolean isWalking(int flags) {
    return (flags & WALKING) != 0;
  }

  public static boolean isWading(int flags) {
    return (flags & WADING) != 0;
  }
}