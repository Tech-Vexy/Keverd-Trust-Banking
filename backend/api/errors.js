export class HttpError extends Error {
  constructor(status, code, message, details = undefined) {
    super(message);
    this.name = "HttpError";
    this.status = status;
    this.code = code;
    this.details = details;
  }
}

export class RepositoryError extends Error {
  constructor(message, { code = undefined, details = undefined, cause = undefined } = {}) {
    super(message, { cause });
    this.name = "RepositoryError";
    this.code = code;
    this.details = details;
  }
}
