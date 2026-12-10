package org.example.flyscrapper.scrape;

/** The "Read page" / "Skip" buttons of the app window, as seen from the search thread. */
public interface UserGate {

    enum Choice { READ, SKIP }

    /** Shows a message and enables the buttons, without waiting. */
    void show(String message);

    /** The button pressed since the last {@link #show}, or null. Does not wait. */
    Choice poll();

    /** Shows the message and waits until a button is pressed. */
    default Choice await(String message) throws InterruptedException {
        show(message);
        Choice c;
        while ((c = poll()) == null) Thread.sleep(200);
        return c;
    }

    /** Clears the message and disables the buttons. */
    void hide();
}
