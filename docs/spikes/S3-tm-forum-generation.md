# S3: Java code from the TM Forum v5 files

**Result: PASS with three mapping lines in the build**, 2026-12-23

## Question

Do the TM Forum v5 files compile with openapi-generator 7.28.0, Spring Boot 4 and Jackson 3, without editing the files?

## Result

| Check | Pass mark | Measured |
|---|---|---|
| TMF622 Product Ordering 5.0.0 and TMF678 Customer Bill 5.0.0 compile | yes, files not edited | yes, 517 class files |
| A sample order is read and written again | same content | same content |

## Method

A small Maven project outside the main build generates both files with `interfaceOnly`, `useSpringBoot4` and `useJackson3`, compiles them and runs one test. The test reads an order into the generated classes, writes it back and compares the two JSON trees. The order has two items, one with a new product and one that points to an existing product, typed characteristics and a related party. Empty lists are left out when writing.

The files are downloaded at a fixed commit and checked against a SHA-256 sum. They are not part of this repository.

Run it with `services/charging/src/test/spikes/tmf/run.sh`. It needs the internet.

## What we learned

- TMF622 does not compile as it comes. The generator gets the inheritance of `GeographicLocation` and its two variants for create and update wrong. The build maps the three names to their parent `Place`. The price: the coordinates of a place are not typed. Orders of this product do not use them.
- TMF678 compiles without any mapping.
- The fallback, hand written records, was not needed.

## Raw data

[data/s3/result.txt](data/s3/result.txt) holds the test result, the number of class files and the checksums. Test: `OrderRoundTripTest`. The mapping stands in the `pom.xml` beside the script. No load was measured, so there is no machine load to report.
