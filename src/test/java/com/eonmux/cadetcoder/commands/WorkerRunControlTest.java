package com.eonmux.cadetcoder.commands;

import com.eonmux.cadetcoder.agents.WorkerRegistry;
import com.eonmux.cadetcoder.test.TestOutputCapture;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The {@code workers show} argument checks, which refuse before the registry is consulted.
 */
public class WorkerRunControlTest {

    private TestOutputCapture output;
    private WorkerRunControl  control;

    @Before
    public void setUp() {
        output  = new TestOutputCapture();
        control = new WorkerRunControl("workers ...", new WorkerRegistry());
    }

    @After
    public void tearDown() {
        output.restore();
    }

    @Test
    public void showWithoutANumberAsksWhichWorker() {
        assertThat(control.show(new String[] {"show"})).isEqualTo(1);

        assertThat(output.getAllOutput()).contains("Which worker? e.g. workers show 2");
    }

    @Test
    public void showWithSomethingOtherThanANumberSaysSo() {
        assertThat(control.show(new String[] {"show", "two"})).isEqualTo(1);

        assertThat(output.getAllOutput()).contains("Not a worker number: two");
    }
}
