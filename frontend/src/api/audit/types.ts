export interface DltMessage {
  id: string;
  topic: string;
  partition: number;
  offset: number;
  errorException: string;
  payloadJson: string;
  failedAt: string;
  isRedriven: boolean;
}
