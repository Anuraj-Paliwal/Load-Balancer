package com.dissertation.loadbalancer;
import org.springframework.stereotype.Component;
import ch.qos.logback.core.net.SyslogOutputStream;
@Component
public class Alien {
    public Alien(){
        System.out.println("Obj Created");
    }
    private int AID;
    private String Aname;
    private String Tech;

    public int getAID() {
        return AID;
    }

    public void setAID(int AID) {
        this.AID = AID;
    }

    public String getAname() {
        return Aname;
    }

    public void setAname(String aname) {
        Aname = aname;
    }

    public String getTech() {
        return Tech;
    }

    public void setTech(String tech) {
        Tech = tech;
    }

    public void show(){
        System.out.println("Hi");
    }
}
