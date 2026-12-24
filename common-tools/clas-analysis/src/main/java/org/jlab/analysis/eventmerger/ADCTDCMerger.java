package org.jlab.analysis.eventmerger;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jlab.detector.banks.RawBank;
import org.jlab.detector.banks.RawBank.OrderType;
import org.jlab.detector.base.DetectorDescriptor;
import org.jlab.detector.base.DetectorType;
import org.jlab.io.base.DataBank;
import org.jlab.io.base.DataEvent;

/**
 * Class for merging of ADC and TDC banks from two events
 * Operates on selectable list of detectors (default DC, FTOF)
 * 
 * @author ziegler
 * @author devita
 */

public class ADCTDCMerger {
    
    private final boolean debug = false;
    
    private boolean suppressDoubleHits = true;
    private boolean preserveHitOrder = true;
    private OrderType[] selectedOrders = {OrderType.NOMINAL, OrderType.BGADDED_NOMINAL, OrderType.BGREMOVED};
    private EventMergerConstants constants;
            
    private DataEvent         event;
    private List<DataEvent>[] bgEvents;
    private int run;
    
    // time shift applied to background hits: TDC counts for TDC banks, ns for waveform banks
    private final Map<DetectorType,Double> timeShifts = new EnumMap<>(DetectorType.class);

    /**
     * ADC-TDC merger tool: merges raw hits from physics and background events, 
     * accounting for pile-ups
     * @param constants 
     * @param signal physics events
     * @param bgs background events
     */
    public ADCTDCMerger(EventMergerConstants constants, DataEvent signal, List<DataEvent>... bgs) {
        this.constants = constants;
        this.event = signal;
        this.bgEvents = bgs;
        if(bgEvents.length!=0 && !bgEvents[0].isEmpty() && bgEvents[0].get(0).hasBank("RUN::config"))
            run = bgEvents[0].get(0).getBank("RUN::config").getInt("run", 0);                
    }

    /**
     * Set pile-up operation mode:
     * keep first hit in time if true or both if false
     * @param value
     */
    public void setSuppressDoubleHits(boolean value) {
        this.suppressDoubleHits = value;
    }

    /**
     * Set flag to control the final hit list order
     * @param value
     */
    public void setPreserveHitOrder(boolean value) {
        this.preserveHitOrder = value;
    }

    /**
     * Set list or order types to save
     * @param orders
     */
    public void setSelectedOrders(OrderType[] orders) {
        this.selectedOrders = orders;
    }
              
    /**
     * Set the time shift applied to background hits of the selected detector:
     * TDC counts for TDC banks (e.g. ATOF::tdc), ns for waveform banks (AHDC::wf)
     * @param detector
     * @param shift
     */
    public void setTimeShift(DetectorType detector, double shift) {
        this.timeShifts.put(detector, shift);
    }

    private double getTimeShift(DetectorType detector) {
        return this.timeShifts.getOrDefault(detector, 0.0);
    }


    /**
     * Reads  ADC bank and returns list of hits
     * 
     * @param detector: detector identifier
     * @param bank: selected DataBank
     * @return list of ADC hits
     */
    public List<DGTZ> readADCs(DetectorType detector,DataBank bank) {
        List<DGTZ> adcStore   = new ArrayList<>();
                        
        if(bank!=null) {
            for (int i = 0; i < bank.rows(); i++) {
                ADC adcData = new ADC(detector);
                adcData.readFromBank(bank, i);

                if(!adcData.isGood()) adcData.skip();
                
                adcStore.add(adcData);
            }
            if(debug) System.out.println("Reading bank " + detector.getName() + "::adc with " + bank.rows() + ", collected " + adcStore.size() + " hits");
        }
        
        return adcStore;
    }
     
    /**
     * Read TDC bank and return list of hit
     * 
     * @param detector: detector identifier
     * @param bank: selected DataBank  
     * @return list of TDC hits
     */
    public List<DGTZ> readTDCs(DetectorType detector, DataBank bank) {
        List<DGTZ> tdcStore   = new ArrayList<>();
                 
        if(bank!=null) {
            boolean tot = false;
            for(String column : bank.getColumnList()) {
                if(column.equals("ToT")) {
                    tot = true;
                    break;
                }
            }
            for (int i = 0; i < bank.rows(); i++) {
                TDC tdcData = new TDC(detector);
                tdcData.readFromBank(bank, i);
                if(tot) {
                    tdcData.readToT(bank, i);
                }
                if(detector==DetectorType.ATOF) {
                    tdcData.readATOF(bank, i);
                }

                if(!tdcData.isRawGood()) tdcData.skip();

                tdcStore.add(tdcData);
            }
        }
        return tdcStore;
    }
    
    
    /**
     * Merge ADC banks for data (signal) and background events for the selected detector and layers
     * In case of multiple hit on same detector element, only first hit in time is kept 
     * unless the double-hit suppression flag, suppressDoubleHits, is set to false
     *
     * @param detector
     * @param layers
     * @param banks
     * @return
     */
    public DataBank mergeADCs(DetectorType detector, List<Integer> layers, List<String> banks){
        
        String bank = banks.get(0);
       
        List<DGTZ> ADCs = new ArrayList<>();
        ADCs.addAll(readADCs(detector,event.getBank(bank)));
        
        List<DataEvent> bgs = bgEvents[0];
        List<DGTZ> bgADCs = new ArrayList<>();
        for(DataEvent bg : bgs) {
            if(!bg.hasBank(bank))
                continue;
            for(DGTZ dgtz : readADCs(detector,bg.getBank(bank))) {
                if(layers==null || layers.contains(dgtz.getLayer()))
                    bgADCs.add((ADC) dgtz);
            }
        }
        if(bgADCs.isEmpty())
            return this.writeToBank(detector, ADCs, bank);
        else 
            return this.writeToBank(detector, this.merge(ADCs, bgADCs), bank);
    }
    
    /**
     * Merge TDC banks for data (signal) and background events for the selected detector and layers
     * Use two background events shifted in time to extend the time range of the backgrounds
     * Multiple hits on the same components are kept if the time distance exceeds the holdoff time
     * 
     * @param detector
     * @param layers
     * @param banks
     * @return
     */
    public DataBank mergeTDCs(DetectorType detector, List<Integer> layers, List<String> banks){
        
        // get physics event hits 
        List<DGTZ> TDCs = new ArrayList<>();
        for(String bank : banks) {
            if(event.hasBank(bank)) {
                TDCs.addAll(readTDCs(detector, event.getBank(bank)));
            }
        }
        
        // get background hits using multiple events dependending on detector        
        int bgSize = constants.getInt(detector, EventMergerEnum.MERGE_SIZE);  
        if(TDCs.isEmpty()) bgSize = 1;
        int bgShift = (int) Math.round(this.getTimeShift(detector));
        // collect bg hits
        List<DGTZ> bgTDCs = new ArrayList<>();
        for(int i=0; i<Math.min(bgSize, bgEvents.length); i++) {
            for(DataEvent bg : bgEvents[i]) {
                for(String bank : banks) {
                    if(bg.hasBank(bank)) {
                        // get TDCs, correct them for jitter and shift them in time
                        int jitter = this.getTDCJitter(detector, bg);
                        for(DGTZ dgtz : readTDCs(detector, bg.getBank(bank))) {
                            TDC tdc = (TDC) dgtz;
                            int layer  = tdc.getLayer();
                            int comp   = tdc.getComponent();
                            if(layers==null || layers.contains(layer)) {
                                int offset = constants.getInt(run, detector, EventMergerEnum.READOUT_WINDOW, 0, layer, comp);
                                tdc.shift(jitter-i*offset+bgShift);
                                bgTDCs.add(tdc);
                            } 
                        }
                    }
                }
            }
        }
        // if no backkground hits were found, return signal event banks
        if(bgTDCs.isEmpty())
            return this.writeToBank(detector, TDCs, banks.get(0));
        else {
            // merge physics and bg hit
            return this.writeToBank(detector, this.merge(TDCs, bgTDCs), banks.get(0));
        }
    }    

    /**
     * Merge physics signals hit with background hits
     * @param signal
     * @param background
     * @return merged list
     */
    public final List<DGTZ> merge(List<DGTZ> signal, List<DGTZ> background) {
                
        for(DGTZ b : background) b.markAsBackground();
        
        List<DGTZ> all = new ArrayList<>();
        all.addAll(signal);
        all.addAll(background);
        Collections.sort(all);
        
        List<DGTZ> merged = new ArrayList<>();
        
        for(int i = 0; i < all.size(); i++) {
            DGTZ dgtz = all.get(i);
            if(dgtz.isRemoved() || !dgtz.isGood()) {
                continue;
            }           
            else if(merged.isEmpty()) {
                if(debug) {
                    System.out.println("\tSkipping DGTZ " + i +"\t");
                    System.out.println(dgtz);
                }
                merged.add(dgtz);
            }
            else {
                DGTZ dgtzOld = merged.get(merged.size()-1);
                if(!dgtz.pilesUp(dgtzOld) || !this.suppressDoubleHits) {
                    if(debug) {
                        System.out.println("Keeping DGTZ " + i);
                        System.out.println(dgtz);
                    }
                    merged.add(dgtz);
                }
                else {
                    if(debug) {
                        System.out.println("\tSkipping DGTZ " + i +"\t");
                        System.out.println(dgtz);
                    }
                    dgtz.remove();
                }
            }
        }
        
        if(this.preserveHitOrder || signal.isEmpty()) {
            all.clear();
            all.addAll(signal);
            all.addAll(background);
        }
        return all;
    }

    /**
     * Write list of hits to bank based on hit status
     * @param detector detector type
     * @param dgtzs list of hits
     * @param name bank name
     * @return hipo bank
     */
    public final DataBank writeToBank(DetectorType detector, List<DGTZ> dgtzs, String name) {
        int size = 0;
        for(DGTZ dgtz : dgtzs) {
            if(dgtz.status()) size++;
        }
        if(size==0) return null;
        
        boolean tot = name.endsWith("tot") || detector==DetectorType.ATOF;
        DataBank bank = event.createBank(name, size);
        int row = 0;
        for (DGTZ dgtz : dgtzs) {
            if(dgtz.status()) {
                dgtz.addToBank(bank, row);
                if(tot) ((TDC) dgtz).addToT(bank, row);
                row++;
            }
        }
        return bank;
    }

    /**
     * Reads a waveform bank (AHDC::wf) and returns the list of hits
     *
     * @param detector detector identifier
     * @param bank selected DataBank
     * @return list of waveform hits
     */
    public List<WF> readWFs(DetectorType detector, DataBank bank) {
        List<WF> wfStore = new ArrayList<>();
        if(bank!=null) {
            for (int i = 0; i < bank.rows(); i++) {
                WF wf = new WF(detector);
                wf.readFromBank(bank, i);
                wfStore.add(wf);
            }
        }
        return wfStore;
    }

    /**
     * Merge waveform banks (AHDC::wf) of the physics (MC) event and of the first background
     * event list, sample by sample:
     * - background row on a channel without signal row: appended after the signal rows,
     *   shifted in time by the detector time shift (ns), see {@link WF#shift(double)}; a further
     *   background row that overlaps it is added to it, see {@link WF#addBackgroundTail(WF, double)};
     * - signal row only: copied unchanged;
     * - signal and background row on the same channel: the signal row keeps its time window
     *   (time, timestamp) and the shifted background samples are added on top of the signal
     *   pulse minus its pedestal, see {@link WF#addBackground(WF, double)}. This is done for all
     *   signal rows of the channel that do not overlap an earlier one.
     * Signal rows keep their position, so that MC::True hitn (AHDC::adc row) keeps its meaning.
     * The generic pile-up suppression is not applied.
     *
     * @param detector
     * @param layers
     * @param banks
     * @return merged bank
     */
    public DataBank mergeWFs(DetectorType detector, List<Integer> layers, List<String> banks) {

        String bank = banks.get(0);
        double shift = this.getTimeShift(detector);

        List<WF> signal = new ArrayList<>();
        if(event.hasBank(bank)) signal.addAll(readWFs(detector, event.getBank(bank)));

        List<DGTZ> merged = new ArrayList<>(signal);
        // rows of each channel: the signal rows or, without signal, the background rows.
        // Of signal rows that overlap in time only the first is used, to add the background once.
        Map<Long,List<WF>> channels = new HashMap<>();
        for(WF wf : signal) {
            if(wf.isBackground()) continue;
            List<WF> rows = channels.computeIfAbsent(wf.channel(), c -> new ArrayList<>());
            if(rows.stream().noneMatch(row -> row.overlaps(wf, 0))) rows.add(wf);
        }
        // background rows of an already merged event
        for(WF wf : signal) {
            if(!wf.isBackground()) continue;
            wf.setDataBaseline(true);
            channels.computeIfAbsent(wf.channel(), c -> new ArrayList<>()).add(wf);
        }
        for(DataEvent bg : bgEvents[0]) {
            if(!bg.hasBank(bank))
                continue;
            for(WF b : readWFs(detector, bg.getBank(bank))) {
                if(layers!=null && !layers.contains(b.getLayer()))
                    continue;
                List<WF> rows = channels.computeIfAbsent(b.channel(), c -> new ArrayList<>());
                b.markAsBackground();
                boolean added = false;
                for(WF row : rows) {
                    if(row.isBackground() && (added || !row.overlaps(b, shift))) continue;
                    if(row.hasDataBaseline()) {
                        row.addBackgroundTail(b, shift);
                    }
                    else {
                        row.addBackground(b, shift);
                        row.setDataBaseline(true);
                    }
                    added = true;
                }
                if(!added) {
                    if(shift != 0) b.shift(shift);
                    b.setDataBaseline(true);
                    rows.add(b);
                    merged.add(b);
                }
            }
        }
        return this.writeToBank(detector, merged, bank);
    }

    private int getTDCJitter(DetectorType detector, DataEvent bg) {
        int offset = getJitterCorrection(event, detector)
                   - getJitterCorrection(bg, detector);
        return offset;
    }
    
    private int getJitterCorrection(DataEvent event, DetectorType detector) {
        // calculate the trigger time jitter correction
        int run = event.getBank("RUN::config").getInt("run", 0);        
        double tdcconv     = constants.getDouble(detector, EventMergerEnum.TDC_CONV);
        double period      = constants.getDouble(run, detector, EventMergerEnum.JITTER_PERIOD);
        int    phase       = constants.getInt(run, detector, EventMergerEnum.JITTER_PHASE);
        int    cycles      = constants.getInt(run, detector, EventMergerEnum.JITTER_CYCLES);
        
        double triggerphase=0;
        long   timestamp = event.getBank("RUN::config").getLong("timestamp", 0);
        if(cycles > 0) triggerphase=period*((timestamp+phase)%cycles);
        int    tdcjitter = (int) (triggerphase/tdcconv);
        return tdcjitter;
    }

    
    public class ADC extends DGTZ {
 
        private int adc;
        private float time;
        private short pedestal;
        private long timestamp;
        private int integral;
        private int amplitude;
        
        public ADC(DetectorType detector) {
            super(detector);
        }
        
        public int getAdc() {
            return adc;
        }

        public float getTime() {
            return time;
        }

        public short getPedestal() {
            return pedestal;
        }

        public long getTimestamp() {
            return timestamp;
        }

        public int getIntegral() {
            return integral;
        }

        public int getAmplitude() {
            return amplitude;
        }
        
        @Override
        public boolean isGood() {
            if(this.getType()==DetectorType.BST || this.getType()==DetectorType.BMT) 
                return super.isGood();
            else
                return super.isGood() && this.adc>0;          
        }

        @Override
        public void addToBank(DataBank bank, int row) {
            super.addToBank(bank, row);
            bank.setInt("ADC",    row, adc);
            bank.setFloat("time", row, time);
            bank.setShort("ped",  row, pedestal);
            if(this.getType()==DetectorType.BST)
                bank.setLong("timestamp", row, timestamp);
            else if(this.getType()==DetectorType.BMT || this.getType()==DetectorType.FMT || this.getType()==DetectorType.FTTRK) {
                bank.setLong("timestamp", row, timestamp);
                bank.setInt("integral",   row, integral);
            }
            else if(this.getType()==DetectorType.BAND)
                bank.setInt("amplitude",  row, amplitude);
        }

        @Override
        public void readFromBank(DataBank bank, int row) {
            super.readFromBank(bank, row);
            this.adc      = bank.getInt("ADC",    row);
            this.time     = bank.getFloat("time", row);
            this.pedestal = bank.getShort("ped",  row);  
            if(this.getType()==DetectorType.BST)
                this.timestamp = bank.getLong("timestamp", row);
            else if(this.getType()==DetectorType.BMT || this.getType()==DetectorType.FMT || this.getType()==DetectorType.FTTRK) {
                this.timestamp = bank.getLong("timestamp", row);
                this.integral  = bank.getInt("integral", row);
            }
            else if(this.getType()==DetectorType.BAND)
                this.amplitude = bank.getInt("amplitude", row);            
        }

        @Override
        public int compareTo(DetectorDescriptor other) {
            ADC o = (ADC) other;
            int CompSec = this.getSector()    < o.getSector()    ? -1 : this.getSector()   == o.getSector() ? 0 : 1;
            int CompLay = this.getLayer()     < o.getLayer()     ? -1 : this.getLayer()    == o.getLayer() ? 0 : 1;
            int CompCom = this.getComponent() < o.getComponent() ? -1 : this.getComponent()== o.getComponent()? 0 : 1;
            int CompOrd = this.getOrder()     < o.getOrder()     ? -1 : this.getOrder()    == o.getOrder()? 0 : 1;
            int CompTim = this.getTime()      < o.getTime()      ? -1 : this.getTime()     == o.getTime()? 0 : 1;

            int value3 = ((CompOrd == 0) ? CompTim : CompOrd);
            int value2 = ((CompCom == 0) ? value3 : CompCom);
            int value1 = ((CompLay == 0) ? value2 : CompLay);
            int value = ((CompSec == 0) ? value1 : CompSec);

            return value;
        }
        
        public void show() {
            System.out.println(this.toString() + " ADC: " + adc + " time: " + time);
        }
    }
    
    public class TDC extends DGTZ {
        
        private int tdc = 0;
        private int tot = -1;
        private long timestamp = 0;
        private int trigger = 0;
        
        public TDC(DetectorType detector) {
            super(detector);
        }

        public int getTdc() {
            return tdc;
        }

        public void setTdc(int tdc) {
            this.tdc = tdc;
        }

        public void shift(int offset) {
            this.tdc += offset;
        }
        
        public boolean isRawGood() {
            return super.isGood() && this.tdc>0;
        }

        @Override
        public boolean isGood() {
            if(this.getType()==DetectorType.ATOF) {
                return super.isGood() && this.tdc!=Integer.MIN_VALUE;
            }
            return super.isGood() && this.tdc>0;
        }

        @Override
        public void addToBank(DataBank bank, int row) {
            super.addToBank(bank, row);
            bank.setInt("TDC", row, tdc);
            if(this.getType()==DetectorType.ATOF) {
                bank.setLong("timestamp", row, timestamp);
                bank.setInt("trigger",    row, trigger);
            }
        }
        
        public void addToT(DataBank bank, int row) {
            if(this.getType()==DetectorType.ATOF)
                bank.setInt("ToT", row, tot);
            else
                bank.setShort("ToT", row, (short) tot);
        }
        
        @Override
        public void readFromBank(DataBank bank, int row) {
            super.readFromBank(bank, row);
            this.tdc = bank.getInt("TDC", row);
        }        
        
        public void readToT(DataBank bank, int row) {
            if(this.getType()==DetectorType.ATOF)
                this.tot = bank.getInt("ToT", row);
            else
                this.tot = bank.getShort("ToT", row);
        }        

        /**
         * Read the ATOF::tdc columns not handled by the generic TDC
         * @param bank
         * @param row
         */
        public void readATOF(DataBank bank, int row) {
            this.timestamp = bank.getLong("timestamp", row);
            this.trigger   = bank.getInt("trigger", row);
        }
        
        @Override
        public boolean pilesUp(DGTZ other){
            // no ATOF holdoff is defined: keep all ATOF hits
            if(this.getType()==DetectorType.ATOF) return false;
            TDC o = (TDC) other;
            double delta = constants.getInt(run, this.getType(), EventMergerEnum.READOUT_HOLDOFF, 0, this.getLayer(), this.getComponent())
                         / constants.getDouble(this.getType(), EventMergerEnum.TDC_CONV);                                   
            if(delta==0) delta = Double.MAX_VALUE;
                
            return  this.getSector()    == o.getSector()    &&
                    this.getLayer()     == o.getLayer()     &&
                    this.getComponent() == o.getComponent() &&
                    this.getOrder()     == o.getOrder()     &&
                    this.tdc-o.tdc<delta;
        }
        
        @Override
        public boolean isInTime() {
            double delta = constants.getInt(run, this.getType(), EventMergerEnum.READOUT_WINDOW, 0, this.getLayer(), this.getComponent());
            return (delta==0 || (this.tdc>0 && this.tdc<delta));
        }
        
        @Override
        public int compareTo(DetectorDescriptor other) {
            TDC o = (TDC) other;
            int CompSec = this.getSector()    < o.getSector()    ? -1 : this.getSector()   == o.getSector() ? 0 : 1;
            int CompLay = this.getLayer()     < o.getLayer()     ? -1 : this.getLayer()    == o.getLayer() ? 0 : 1;
            int CompCom = this.getComponent() < o.getComponent() ? -1 : this.getComponent()== o.getComponent()? 0 : 1;
            int CompOrd = this.getOrder()     < o.getOrder()     ? -1 : this.getOrder()    == o.getOrder()? 0 : 1;
            int CompTim = this.getTdc()       < o.getTdc()       ? -1 : this.getTdc()      == o.getTdc()? 0 : 1;

            int value3 = ((CompOrd == 0) ? CompTim : CompOrd);
            int value2 = ((CompCom == 0) ? value3 : CompCom);
            int value1 = ((CompLay == 0) ? value2 : CompLay);
            int value = ((CompSec == 0) ? value1 : CompSec);

            return value;
        }
        
        public void show() {
            System.out.println(this.toString() + " TDC: " + tdc);
        }
    }

    public class WF extends DGTZ {

        // PITCH and TICK mirror org.jlab.detector.pulse.ModeAHDC samplingTime and dream_clock;
        // ADCSAT its saturation threshold ADC_LIMIT.
        public static final int    NSAMPLES = 30;     // AHDC::wf s1..s30
        public static final double PITCH    = 48.0;   // ns per sample (ModeAHDC samplingTime)
        public static final double TICK     = 8.0;    // ns per fine-timestamp unit (timestamp & 7)
        public static final int    NPED     = 4;      // samples used for the pedestal
        public static final double PEDMARGIN = 30.0;  // ADC counts, twice the simulated noise
        public static final int    ADCSAT   = 3600;   // samples above it are saturated
        public static final int    ADCMAX   = 4095;   // 12-bit maximum

        private long timestamp;
        private int time;
        private boolean dataBaseline = false;
        private final short[] samples = new short[NSAMPLES];

        public WF(DetectorType detector) {
            super(detector);
        }

        public boolean hasDataBaseline() {
            return dataBaseline;
        }

        public void setDataBaseline(boolean value) {
            this.dataBaseline = value;
        }

        public long getTimestamp() {
            return timestamp;
        }

        public int getTime() {
            return time;
        }

        public long channel() {
            return (((long) this.getSector()*256 + this.getLayer())*65536 + this.getComponent())*256 + this.getOrder();
        }

        /**
         * Baseline of the waveform: mean of the first NPED samples or, if that is more than
         * PEDMARGIN too high, the lowest mean of up to NPED consecutive stored samples ending at
         * any sample. The first samples are too high when a large early pulse already rises in
         * them, or when the waveform starts on the tail of an earlier pulse. The lowest mean
         * alone would be biased low by the noise.
         * @return baseline in ADC counts
         */
        public double pedestal() {
            int n = Math.max(1, this.storedSamples());
            double first = 0;
            double lowest = Double.MAX_VALUE;
            double sum = 0;
            for(int i=0; i<n; i++) {
                sum += samples[i];
                if(i>=NPED) sum -= samples[i-NPED];
                double mean = sum/Math.min(i+1, NPED);
                if(i<NPED) first = mean;
                lowest = Math.min(lowest, mean);
            }
            return first-lowest>PEDMARGIN ? lowest : first;
        }

        /**
         * @return number of stored samples: index of the last non-zero sample + 1
         */
        public int storedSamples() {
            for(int i=NSAMPLES-1; i>=0; i--)
                if(samples[i]!=0) return i+1;
            return 0;
        }

        private int phase() {
            return (int) (timestamp & 7);
        }

        /**
         * Shift the waveform in time by delta (ns): whole samples go to time (time_ZS), the
         * remainder to the fine-timestamp phase (timestamp &amp; 7, 8 ns ticks), carrying into
         * time whenever the phase reaches one sample (48 ns). Residual &le; 4 ns.
         * @param delta time shift in ns
         */
        public void shift(double delta) {
            double total = this.phase()*TICK + delta;
            int    carry = (int) Math.floor(total/PITCH);
            int    phase = (int) Math.round((total - carry*PITCH)/TICK);
            int    ticksPerSample = (int) Math.round(PITCH/TICK);
            if(phase>=ticksPerSample) {
                carry++;
                phase -= ticksPerSample;
            }
            this.time += carry;
            this.timestamp = (this.timestamp & ~7L) | phase;
        }

        /**
         * Sample offset k such that background sample i+k, shifted by delta (ns), is the
         * nearest in time to signal sample i
         * @param bg background waveform
         * @param delta background time shift in ns
         * @return k
         */
        public int sampleOffset(WF bg, double delta) {
            double dt = (this.time - bg.time)*PITCH + (this.phase() - bg.phase())*TICK - delta;
            return (int) Math.round(dt/PITCH);
        }

        /**
         * @param bg background waveform
         * @param delta background time shift in ns
         * @return true if stored samples of the two waveforms coincide in time
         */
        public boolean overlaps(WF bg, double delta) {
            int k = this.sampleOffset(bg, delta);
            return k < bg.storedSamples() && k + this.storedSamples() > 0;
        }

        /**
         * Add a background waveform on this (signal) waveform, keeping this time window:
         * s[i] = s[i] - ped + s_bg[i+k], with ped the signal baseline, see {@link #pedestal()}.
         * @param bg background waveform
         * @param delta background time shift in ns
         */
        public void addBackground(WF bg, double delta) {
            this.addSamples(bg, delta, this.pedestal());
        }

        /**
         * Superpose an additional background waveform on a waveform that already holds one
         * background baseline: s[i] = s[i] - base + s_bg[i+k], with base the baseline of the
         * additional background waveform, see {@link #pedestal()}.
         * @param bg background waveform
         * @param delta background time shift in ns
         */
        public void addBackgroundTail(WF bg, double delta) {
            this.addSamples(bg, delta, bg.pedestal());
        }

        /**
         * s[i] = s[i] - base + s_bg[i+k], clipped to [0, ADCMAX]. Outside the stored background
         * samples the nearest one is held, so that no step is added at either end of the
         * background waveform. A saturated sample of either waveform is not lowered.
         */
        private void addSamples(WF bg, double delta, double base) {
            int k    = this.sampleOffset(bg, delta);
            int nSig = this.storedSamples();
            int last = Math.max(0, bg.storedSamples()-1);
            for(int i=0; i<nSig; i++) {
                int j = Math.max(0, Math.min(last, i+k));
                long value = Math.round(samples[i] - base + bg.samples[j]);
                int  max   = Math.max(samples[i], bg.samples[j]);
                if(max>ADCSAT) value = Math.max(max, value);
                samples[i] = (short) Math.max(0, Math.min(ADCMAX, value));
            }
        }

        @Override
        public void addToBank(DataBank bank, int row) {
            super.addToBank(bank, row);
            bank.setLong("timestamp", row, timestamp);
            for(int i=0; i<NSAMPLES; i++)
                bank.setShort("s"+(i+1), row, samples[i]);
            bank.setInt("time", row, time);
        }

        @Override
        public void readFromBank(DataBank bank, int row) {
            super.readFromBank(bank, row);
            this.timestamp = bank.getLong("timestamp", row);
            for(int i=0; i<NSAMPLES; i++)
                this.samples[i] = bank.getShort("s"+(i+1), row);
            this.time = bank.getInt("time", row);
        }
    }

    public class DGTZ extends DetectorDescriptor {

        private boolean background = false;
        private boolean removed = false;
        private boolean skip = false;
        
        public DGTZ(DetectorType detector) {
            super(detector);
        }

        public DGTZ(DetectorType detector, byte sector, byte layer, short component, byte order) {
            super(detector);
            this.setSectorLayerComponent(sector, layer, component);
            this.setOrderAndType(order);
        }

        public final void setOrderAndType(int order) {
            OrderType type = OrderType.getType(order);
            this.setOrder(order - type.getTypeId());
            if(type==OrderType.DECREMOVED) 
                this.skip       = true;
            else if(type==OrderType.DECREMOVED_BG) { 
                this.skip       = true;
                this.background = true;                
            }
            else if(type==OrderType.BGREMOVED) 
                this.removed    = true;
            else if(type==OrderType.BGADDED_NOMINAL) 
                this.background = true;
            else if(type==OrderType.BGREMOVED_BG) {
                this.removed    = true;
                this.background = true;                
            }
        }
        
        public boolean isGood() {
            return !skip;
        }

        public void skip() {
            this.skip = true;
        }
        
        public boolean isRemoved() {
            return removed;
        }

        public void remove() {
            this.removed = true;
        }

        public boolean isBackground() {
            return background;
        }

        public void markAsBackground() {
            this.background = true;
        }

        public boolean status() {
            if(!this.isInTime())
                return false;
            else if(this.getType()==DetectorType.ATOF && this.getOrderType()!=OrderType.NOMINAL && this.getOrderType()!=OrderType.BGADDED_NOMINAL)
                return false;
            else {
                for(OrderType o : selectedOrders) {
                    if(this.getOrderType()==o)
                        return true;
                }
            }
            return false;
        }

        public RawBank.OrderType getOrderType() {
            if(this.isBackground() && !this.isGood())
                return OrderType.DECREMOVED_BG;
            else if(!this.isGood())
                return OrderType.DECREMOVED;
            else if(this.isBackground() && this.isRemoved())
                return OrderType.BGREMOVED_BG;
            else if(this.isBackground())
                return OrderType.BGADDED_NOMINAL;
            else if(this.isRemoved())
                return OrderType.BGREMOVED;
            else
                return OrderType.NOMINAL;

        }

        public int getLabeledOrder() {
            // the ATOF hit finder reads the raw order (bar up/down), so the merging status is
            // not encoded in it and only retained hits are written (status)
            if(this.getType()==DetectorType.ATOF)
                return this.getOrder();
            return this.getOrder()+this.getOrderType().getTypeId();
        }

        public void addToBank(DataBank bank, int row) {
            bank.setByte("sector",     row, (byte)  this.getSector());
            bank.setByte("layer",      row, (byte)  this.getLayer());
            bank.setShort("component", row, (short) this.getComponent());
            bank.setByte("order",      row, (byte)  this.getLabeledOrder()); 
        }

        public void readFromBank(DataBank bank, int row) {
            byte sector     = bank.getByte("sector",     row);
            byte layer      = bank.getByte("layer",      row);
            short component = bank.getShort("component", row);
            byte order      = bank.getByte("order",      row);
            this.setSectorLayerComponent(sector, layer, component);
            this.setOrderAndType(order);
        }

        public boolean pilesUp(DGTZ o){
            return  this.getSector()    == o.getSector()    &&
                    this.getLayer()     == o.getLayer()     &&
                    this.getComponent() == o.getComponent() &&
                    this.getOrder()     == o.getOrder();
        }

        public boolean isInTime() {
            return true;
        }

        @Override
        public String toString() {
            String s = "Sector/Layer/Component/Order: " + this.getSector() + 
                                                    "/" + this.getLayer() + 
                                                    "/" + this.getComponent() + 
                                                    "/" + this.getOrder();
            s += " Good/Bg/Rm:" +this.isGood() + "/" + this.isBackground() + "/" + this.isRemoved();
            return s;
        }
    }

}
