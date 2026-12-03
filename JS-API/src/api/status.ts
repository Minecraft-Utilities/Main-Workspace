import { type Http, toResult } from "../http";
import type { MojangStatusResponse, Result, ServiceHistoryResponse } from "../types";

export class StatusApi {
  constructor(private readonly http: Http) {}

  /**
   * Fetches the current status of Mojang's services, including their 30 day daily history.
   *
   * @returns the status report, or the error if one occurred
   */
  fetch(): Promise<Result<MojangStatusResponse>> {
    return toResult(this.http.client.GET("/status"));
  }

  /**
   * Fetches the last 30 days of a single service at hourly resolution.
   *
   * @param id the id of the service
   * @returns the service history, or the error if one occurred
   */
  history(id: string): Promise<Result<ServiceHistoryResponse>> {
    return toResult(this.http.client.GET("/status/{id}", { params: { path: { id } } }));
  }
}
