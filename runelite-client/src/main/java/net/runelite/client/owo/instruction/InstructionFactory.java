package net.runelite.client.owo.instruction;

import net.runelite.api.Point;

import java.util.ArrayList;
import java.util.List;

public class InstructionFactory {
    private static final int tickMillis = 600;
    public static final String RIGHT_CLICK_BUTTON = "Right";
    public static final String Left_CLICK_BUTTON = "Left";
    public static final String MIDDLE_CLICK_BUTTON = "Middle";

    /**
     * Create command to click at the current coordinates and waits for 1-2 ticks
     * @param x Coordinate x to click
     * @param y Coordinate y to click
     */
    public static Command createClickCommand(int x, int y) {
        return new Command(List.of(createClickInstruction(x, y)));
    }

    public static Command createClickCommand(Point point) {
        return createClickCommand(point.getX(), point.getY());
    }

    public static Command createHoverCommand(Point point) {
        return createHoverCommand(point, 6);
    }

    public static Command createHoverCommand(Point point, int radius) {
        return new Command(List.of(new Instruction(InstructionType.HOVER, InstructionParameters.builder()
                .x(point.getX()).y(point.getY()).radius(radius).build())));
    }

    public static Command createClickCommand(Point point, int radius) {
        Instruction click = createClickInstruction(point);
        click.getParameters().setRadius(radius);
        return new Command(List.of(click));
    }

    public static Command createShiftClickCommand(int x, int y) {
        return createShiftClickCommand(x, y, 1);
    }

    /**
     * Create command to click at the current coordinates and waits for 1-2 ticks
     * @param x Coordinate x to click
     * @param y Coordinate y to click
     * @param sleepTicks number of ticks to sleep
     */
    public static Command createClickCommand(int x, int y, int sleepTicks) {
        return new Command(List.of(
                createClickInstruction(x, y),
                createIdleByMillisInstruction(sleepTicks * tickMillis, sleepTicks * tickMillis + tickMillis)
        ));
    }

    public static Command createClickAllCommand(List<Point> points, int minMilliseconds, int maxMilliseconds) {
        List<Instruction> clicks = new ArrayList<>();
        for (Point point : points) {
            clicks.add(createClickInstruction(point));
        }
        Command command = createSpacedClicks(clicks, minMilliseconds, maxMilliseconds);
        // Existing callers also expect a pause after the last click.
        if (!clicks.isEmpty()) {
            command.getInstructions().add(createIdleByMillisInstruction(minMilliseconds, maxMilliseconds));
        }
        return command;
    }

    public static Command createSpacedClicks(List<Instruction> clicks, int minMilliseconds, int maxMilliseconds) {
        List<Instruction> instructions = new ArrayList<>();
        for (Instruction click : clicks) {
            if (!instructions.isEmpty()) {
                instructions.add(createIdleByMillisInstruction(minMilliseconds, maxMilliseconds));
            }
            instructions.add(click);
        }
        return new Command(instructions);
    }

    public static Instruction createClickInstruction(int x, int y) {
        return createClickInstruction(x, y, Left_CLICK_BUTTON);
    }

    public static Instruction createClickInstruction(int x, int y, String clickButton) {
        InstructionParameters instructionParameters = InstructionParameters.builder()
                .x(x)
                .y(y)
                .clickButton(clickButton)
                .build();
        return new Instruction(InstructionType.CLICK, instructionParameters);
    }

    public static Instruction createClickInstruction(Point point) {
        return createClickInstruction(point.getX(), point.getY());
    }

    public static Instruction createClickStormInstruction(Point point, int count) {
        return createClickStormInstruction(point.getX(), point.getY(), false, count);
    }

    public static Instruction createClickStormInstruction(int x, int y, boolean isShift, int count) {
        InstructionParameters instructionParameters = InstructionParameters.builder()
                .x(x)
                .y(y)
                .isShift(isShift ? 1 : 0)
                .count(count)
                .clickButton(Left_CLICK_BUTTON)
                .build();
        return new Instruction(InstructionType.CLICKSTORM, instructionParameters);
    }

    public static Command createClickStormCommand(Point point, int count) {
        return new Command(List.of(createClickStormInstruction(point, count)));
    }

    public static Command createShiftClickCommand(int x, int y, int sleepTicks) {
        return new Command(List.of(
                createShiftClickInstruction(x, y),
                createIdleByMillisInstruction(sleepTicks * tickMillis, sleepTicks * tickMillis + tickMillis)
        ));
    }

    public static Instruction createShiftClickInstruction(int x, int y) {
        InstructionParameters instructionParameters = InstructionParameters.builder()
                .x(x)
                .y(y)
                .isShift(1)
                .clickButton(Left_CLICK_BUTTON)
                .build();
        return new Instruction(InstructionType.CLICK, instructionParameters);
    }

    public static Command createSimpleIdleCommand(int minWaitMillis, int maxWaitMillis) {
        return new Command(List.of(createIdleByMillisInstruction(minWaitMillis, maxWaitMillis)));
    }

    public static Instruction createIdleByTicksInstruction(int tickMin, int tickMax) {
        InstructionParameters instructionParameters = InstructionParameters.builder()
                .waitMinMillis(tickMin * tickMillis)
                .waitMaxMillis(tickMax * tickMillis)
                .build();
        return new Instruction(InstructionType.SLEEP, instructionParameters);
    }

    public static Instruction createIdleByMillisInstruction(int minWaitMillis, int maxWaitMillis) {
        InstructionParameters instructionParameters = InstructionParameters.builder()
                .waitMinMillis(minWaitMillis)
                .waitMaxMillis(maxWaitMillis)
                .build();
        return new Instruction(InstructionType.SLEEP, instructionParameters);
    }

    public static Command createTypeCommand(String key) {
        return new Command(List.of(createTypeInstruction(key)));
    }

    public static Command createTypeCommandWithPreWait(String key, int waitMillis) {
        return new Command(List.of(
           createIdleByMillisInstruction(waitMillis, waitMillis + 200),
           createTypeInstruction(key)
        ));
    }

    public static Instruction createTypeInstruction(String key) {
        InstructionParameters typeParams = InstructionParameters.builder()
                .keys(List.of(key))
                .build();
        return new Instruction(InstructionType.TYPE, typeParams);
    }

    /**
     * Create command to sleep for 1-2 ticks
     */
    public static Command createDefaultIdle() {
        return new Command(List.of(createIdleByMillisInstruction(tickMillis, tickMillis * 2)));
    }

    public static Command createBankTransactionCommand(List<Point> points) {
        return createBankTransactionCommand(points, null);
    }

    public static Command createBankTransactionCommand(List<Point> points, Integer radius) {
        List<Instruction> instructions = new ArrayList<>();

        for (Point point : points) {
            Instruction click = createClickInstruction(point);
            click.getParameters().setRadius(radius);
            instructions.add(click);
        }

        // Wait for withdraw action to complete before closing
        instructions.add(createIdleByMillisInstruction(300, 600));

        instructions.add(createTypeInstruction("{Esc}"));

        return new Command(instructions);
    }

    public static Command createClickAndConfirmCommand(int x, int y, int tickWait) {
        InstructionParameters clickParams = InstructionParameters.builder()
                .x(x)
                .y(y)
                .clickButton(Left_CLICK_BUTTON)
                .build();
        Instruction click = new Instruction(InstructionType.CLICK, clickParams);

        InstructionParameters afterClickWaitParams = InstructionParameters.builder()
                .waitMinMillis(tickMillis * tickWait)
                .waitMaxMillis(tickMillis * tickWait + tickMillis)
                .build();
        Instruction afterClickWait = new Instruction(InstructionType.SLEEP, afterClickWaitParams);

        InstructionParameters typeParams = InstructionParameters.builder()
                .keys(List.of(" "))
                .build();
        Instruction confirm = new Instruction(InstructionType.TYPE, typeParams);

        InstructionParameters waitParams = InstructionParameters.builder()
                .waitMinMillis(tickMillis * 3)
                .waitMaxMillis(tickMillis * 6)
                .build();
        Instruction wait = new Instruction(InstructionType.SLEEP, waitParams);

        return new Command(List.of(click, afterClickWait, confirm, wait));
    }
}
