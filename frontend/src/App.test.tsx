import { render, screen } from "@testing-library/react";
import { App } from "./App";

describe("App", () => {
  it("names the exchange", () => {
    render(<App />);
    expect(screen.getByRole("heading", { name: "LMAX Exchange" })).toBeInTheDocument();
  });
});
