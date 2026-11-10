package ca.salmanfs.watcher.config;

import ca.salmanfs.watcher.application.port.Sink;
import java.util.List;

/** The sinks switched on for this deployment, in dispatch order. */
public record EnabledSinks(List<Sink> sinks) {

  public EnabledSinks {
    sinks = List.copyOf(sinks);
  }
}
