package com.translationcore.policy;

/**
 * Pure Java IPC caller authorization policy.
 * Unknown sender UIDs (< 0) are strictly rejected for broadcast receivers by default.
 */
public final class CallerIdentityPolicy {
  public static final int SYSTEM_UID = 1000;
  public static final int ROOT_UID = 0;

  public enum Decision {
    ALLOW_SELF,
    ALLOW_ROOT,
    ALLOW_SYSTEM,
    ALLOW_HOST_PACKAGE,
    REJECT_UNKNOWN_UID,
    REJECT_UNAUTHORIZED_UID,
    REJECT_LOOKUP_FAILED
  }

  private CallerIdentityPolicy() {}

  public static boolean isAllowed(Decision decision) {
    return decision == Decision.ALLOW_SELF
        || decision == Decision.ALLOW_ROOT
        || decision == Decision.ALLOW_SYSTEM
        || decision == Decision.ALLOW_HOST_PACKAGE;
  }

  public static Decision evaluateBroadcastSender(
      int sentFromUid,
      int myUid,
      String[] packagesForUid,
      String expectedHostPackage,
      boolean lookupFailed) {
    if (sentFromUid < 0) {
      return Decision.REJECT_UNKNOWN_UID;
    }
    if (sentFromUid == ROOT_UID) {
      return Decision.ALLOW_ROOT;
    }
    if (sentFromUid == myUid) {
      return Decision.ALLOW_SELF;
    }
    if (lookupFailed) {
      return Decision.REJECT_LOOKUP_FAILED;
    }
    if (packagesForUid != null && expectedHostPackage != null && !expectedHostPackage.isEmpty()) {
      for (String pkg : packagesForUid) {
        if (expectedHostPackage.equals(pkg)) {
          return Decision.ALLOW_HOST_PACKAGE;
        }
      }
    }
    return Decision.REJECT_UNAUTHORIZED_UID;
  }

  public static Decision evaluateProviderCaller(
      int callingUid,
      int myUid,
      String[] packagesForUid,
      String expectedHostPackage,
      boolean lookupFailed) {
    if (callingUid < 0) {
      return Decision.REJECT_UNKNOWN_UID;
    }
    if (callingUid == ROOT_UID) {
      return Decision.ALLOW_ROOT;
    }
    if (callingUid == SYSTEM_UID) {
      return Decision.ALLOW_SYSTEM;
    }
    if (callingUid == myUid) {
      return Decision.ALLOW_SELF;
    }
    if (lookupFailed) {
      return Decision.REJECT_LOOKUP_FAILED;
    }
    if (packagesForUid != null && expectedHostPackage != null && !expectedHostPackage.isEmpty()) {
      for (String pkg : packagesForUid) {
        if (expectedHostPackage.equals(pkg)) {
          return Decision.ALLOW_HOST_PACKAGE;
        }
      }
    }
    return Decision.REJECT_UNAUTHORIZED_UID;
  }
}
