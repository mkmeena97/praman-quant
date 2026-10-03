package dev.pramanquant.risk;

@FunctionalInterface
public interface Sizer {
    Sizing size(SizingRequest request);
}
