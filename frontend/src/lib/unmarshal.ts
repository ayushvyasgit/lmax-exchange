import type { DecodedCommand, ReplicaEntry, UnmarshalStatus } from "../types";
import { preventionSuffix } from "./prevention";

export function describeDecoded(command: DecodedCommand): string {
  if (command.kind === "CANCEL") {
    return `CANCEL ${command.cancelOrderId ?? "?"}`;
  }
  const price = command.price ?? "MKT";
  const account = command.accountId ? ` · ${command.accountId}` : "";
  const client = command.clientOrderId ? ` · ${command.clientOrderId}` : "";
  const quantity = command.quantity ?? 0;
  return `${command.side} ${quantity} ${command.symbol} @ ${price} ${command.type} ${command.timeInForce}${account}${client}${preventionSuffix(command.prevention)}`;
}

export function decodedAgrees(
  command: DecodedCommand | null,
  replica: Pick<ReplicaEntry, "index" | "line"> | null,
): boolean {
  if (!command || !replica) {
    return false;
  }
  return command.index === replica.index && command.line === replica.line;
}

export function describeDecodeReject(status: UnmarshalStatus): string | null {
  if (status.rejected === 0 || status.lastReject == null) {
    return null;
  }
  const detail = status.lastRejectDetail ? `: ${status.lastRejectDetail}` : "";
  return `Last decode reject ${status.lastReject} at index ${status.lastRejectIndex}${detail}`;
}

export function describeUnmarshal(
  status: UnmarshalStatus,
  replica: Pick<ReplicaEntry, "index" | "line"> | null,
): string {
  if (status.command == null) {
    return describeDecodeReject(status) ?? "No command has been decoded.";
  }
  const text = describeDecoded(status.command);
  if (decodedAgrees(status.command, replica)) {
    return `Decoded #${status.command.index} ${text} · matches this line`;
  }
  if (replica && status.command.index === replica.index) {
    return `Decoded #${status.command.index} ${text} · disagrees with this line`;
  }
  if (replica) {
    return `Decoded #${status.command.index} ${text} · replica line is #${replica.index}`;
  }
  return `Decoded #${status.command.index} ${text} · the replica has no line yet`;
}

export function describeUnmarshalCounts(status: UnmarshalStatus): string {
  const malformed =
    status.malformed === 1 ? " · 1 malformed" : status.malformed > 1 ? ` · ${status.malformed} malformed` : "";
  return `Decoded ${status.decoded} · Rejected ${status.rejected}${malformed}`;
}

export type UnmarshalTone = "ok" | "wait" | "bad";

export function unmarshalTone(
  status: UnmarshalStatus,
  replica: Pick<ReplicaEntry, "index" | "line"> | null,
): UnmarshalTone {
  if (status.command && replica && status.command.index === replica.index && status.command.line !== replica.line) {
    return "bad";
  }
  if (status.malformed > 0 && status.command == null) {
    return "bad";
  }
  if (status.rejected > 0) {
    return "wait";
  }
  if (status.command != null && replica != null && status.command.index !== replica.index) {
    return "wait";
  }
  return "ok";
}
