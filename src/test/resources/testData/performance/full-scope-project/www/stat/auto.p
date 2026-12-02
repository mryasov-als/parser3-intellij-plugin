@auto[]
$MAIN:TestType_3828[field_3761]
^if($env:REMOTE_ADDR eq 'test_address'){$MAIN:TestType_3828[field_1273]}
$MAIN:field_3829[^table::create{field_3830	field_3831
field_1212	a
field_1721	b
field_92	v
field_3832	g
field_2240	d
field_1389	e
field_2759	field_3833
field_1359	field_1616
field_1350	z
field_116	i
field_1352	y
field_1219	k
field_3834	l
field_3835	m
field_3836	n
field_3837	o
field_3744	p
field_3838	r
field_104	s
field_2239	t
field_1353	u
field_3839	f
field_3840	h
field_3841	field_3842
field_3574	field_3843
field_3844	field_162
field_3845	field_162
field_3846
field_3847	i
field_3848
field_3849	e
field_3850	field_3851
field_529	field_3852
}]

$MAIN:field_3853(0)

@field_238[]
$TestType_2903[^field_3854[]]

<script src="/stat/js/field_3855.src.js"></script>
<script src="/stat/js/field_3856.5.1.min.js"></script>
$f[^file::load[text;js.js]]
<script>
	^taint[as-is][$f.text]
</script>

$f[^file::load[text;css.css]]
<style>
	^taint[as-is][$f.text]
</style>
<h1>TestType_3857 TestType_2687 field_1360 field_1216 field_3858</h1>

^if($form:field_3859 eq 'field_2950'){^field_3860[]}

$field_3861[^table::create{name	uri
field_3862 field_3863
field_3864 field_3865	month
field_3864 field_3866	field_2785
field_3864 field_3867	year
field_1216 field_3858	field_3015
}]



$field_3868[^table::create{name	uri}]
^if($TestType_2903.type eq 'field_2853'){
$field_3868[^table::create{name	uri
field_3869
field_3870 field_3255 (^int:sql{select count(*) from field_2698 where field_674 is null and field_2697 = 0})	field_2950
field_2961 (^int:sql{select count(*) from field_2698 where field_2697 = 0 AND field_674 is not null})	field_3871
field_3280 (^int:sql{select count(*) from field_2698 where field_2697 = 1 and field_674 is null})	field_3872
field_3873 (^int:sql{select count(*) from field_2698 where field_2697 = 2})	field_3874
}]
}($TestType_2903.type eq 'field_756'){
	$field_3875[^field_3876[
		$.field_756(true)
		$.field_3877[$TestType_2903.field_2898]
	]]
$field_3868[^table::create{name	uri
field_3869
field_3870 field_3255 ($field_3875.field_3878)	field_2950
}]
}

^if($field_3868){
	<div class="field_3879">
		^field_3868.menu{
			^if($form:field_3859 eq $field_3868.uri){
				<strong>$field_3868.name</strong>
			}{
				<a href="./^if(def $field_3868.uri){?field_3859=$field_3868.uri}">$field_3868.name</a>
			}
		}[/]
	</div>
}

$field_3880[^table::create{name	uri
field_120 field_3531
field_120 field_3191	field_2841
}]

^if(!def $form:field_3859){

$field_3881[^table::create{name	uri
field_3882
field_3019	table
}]

	<div class="field_3879" style="field_3883:right">
		^field_3881.menu{
			^if($form:field_3884 eq $field_3881.uri){
				<strong>$field_3881.name</strong>
			}{
				<a href="^field_3885[field_3884;$field_3881.uri]">$field_3881.name</a>
			}
		}[/]
	</div>

	^rem{Тестовый комментарий: field_120 field_3531 / field_120 field_3191}
	<div class="field_3879">
		^field_3880.menu{
			^if($form:type eq $field_3880.uri){
				<strong>$field_3880.name</strong>
			}{
				<a href="./^if(def $field_3880.uri){?type=$field_3880.uri^if(def $form:field_2786){&field_2786=$form:field_2786}}{^if(def $form:field_2786){?field_2786=$form:field_2786}}">$field_3880.name</a>
			}
		}[/]
	</div>

	^rem{Тестовый комментарий: field_3886}
	<div class="field_3879">
		^field_3861.menu{
			^if($form:field_2786 eq $field_3861.uri){
				<strong>$field_3861.name</strong>
			}{
				<a href="^field_3885[field_2786;$field_3861.uri]">$field_3861.name</a>
			}
		}[/]
	</div>
}

^switch[$form:field_3859]{
	^if($TestType_2903.type eq 'field_2853'){
		^case[field_2950;field_3871;field_3874;field_3872]{
			^field_3887[]
		}
	}($TestType_2903.type eq 'field_756'){
		^case[field_2950]{
			^field_3887[]
		}
	}
	^case[]{^field_3888[]}
}

@field_3888[]

$field_3889[^table::create{name	uri
field_2961
field_3890	field_2590
field_1216	all
}]

^if(!def $form:field_674 && !def $form:type && $TestType_2903.type eq 'field_2853'){
	^rem{Тестовый комментарий: field_2961 / field_3890 / field_1216}
	<div class="field_3879">
	^field_3889.menu{
		^if($form:group eq $field_3889.uri){
			<strong>$field_3889.name</strong>
		}{
			<a href="^field_3885[group;$field_3889.uri]">$field_3889.name</a>
		}
	}[/]
	</div>
}

$field_3891[^table::create{name	uri
field_3892
field_3893	field_3894
field_3895	field_3896
}]

$field_3897[^table::create{name	uri
field_1216
field_120 field_2996	1
}]

^if(!def $form:group && !def $form:field_674 && !def $form:type && ($TestType_2903.type eq 'field_2853' || $TestType_2903.type eq 'field_756')){
	<div class="field_3879">
		^field_3891.menu{
			^if($form:field_3898 eq $field_3891.uri){
				<strong>$field_3891.name</strong>
			}{
				<a href="./^field_3885[field_3898;$field_3891.uri]">$field_3891.name</a>
			}
		}[/]
	</div>
}

^if(!def $form:group && !def $form:field_674 && !def $form:type && $TestType_2903.type eq 'field_2853'){
	<div class="field_3879">
		^field_3897.menu{
			^if($form:field_3899 eq $field_3897.uri){
				<strong>$field_3897.name</strong>
			}{
				<a href="./^field_3885[field_3899;$field_3897.uri]">$field_3897.name</a>
			}
		}[/]
	</div>
}

^if(def $form:field_674){
	^field_3900[]
	^return[]
}
^if($form:type eq 'field_2841'){
	^field_3901[]
    ^return[]
}



$field_1949[^hash::create[]]
^if(!def $form:field_2786){$field_1949.limit(1255)}

^if(!def $form:group && ^form:field_3899.int(0)){
	^rem{Тестовый комментарий: field_120 field_3902 field_2996}
	^use[field_1961.p]
	^field_1961:TestType_1976.foreach[;field_3903]{
		$field_2179[^field_3904[^table::create{id^#0A$field_3903.id}]]
		$field_3905[
			$.field_2722[$field_2179]
		]
		$field_3906[^field_2797[$field_3905]]
		^continue(!$field_3906)
		$field_1949.field_3907(true)
		$field_1949.field_3908[$field_3903.name]
		$field_1949.sum(true)
		^field_3909[$field_3906;$field_1949]
		<br /><br />
	}
}{
	$field_3906[^field_2797[]]
	^field_3909[$field_3906;$field_1949]
}

<div class="field_795">
	^field_3910.foreach[;v]{
		^continue(!def $v.field_700)
		<div class="field_3911">
			<div class="field_3912">$v.title</div>
			<div class="field_3913">$v.field_700</div>
		</div>
	}
</div>


@field_2797[field_1949][locals]
$result[^hash::create[]]
^if(!($field_1949 is 'hash')){$field_1949[^hash::create[]]}
$field_3914[]
^if($form:group ne 'all'){
	^if($form:group eq 'field_2590'){
		$field_3914[AND b.field_674 is null]
	}{
		$field_3914[AND b.field_674 is not null AND b.field_674 <> 'field_2374']
	}
}
^if(^field_1949.contains[field_3914]){
	$field_3914[$field_1949.field_3914]
}

$list[^table::sql{
	SELECT
		SUM(t.field_607) AS field_607, TestType_3915(DISTINCT(b.id)) AS field_2179,
		b.field_674, b.name,
		p.field_682, p.field_2621
		^if($field_1949.field_1901){
			,field_3916.field_2192
		}
	FROM
		field_2724 AS t,
		field_1785 AS r,
		^if($field_1949.field_1901){
			field_2182 AS field_3916,
		}
		field_2698 AS b
		LEFT JOIN field_1975.field_1805 AS p ON p.field_674 = TestType_3917(b.field_674 TestType_3918 field_3919)
	WHERE
		b.id = t.field_2693
		$field_3914
		^if(def $form:field_3920){
			AND b.field_674 = '$form:field_3920'
		}($field_1949.field_2722){
			AND b.field_674 in (^field_1949.field_2722.menu{'$field_1949.field_2722.field_674'}[,])
		}
		AND r.field_2208 = t.field_2714
		AND r.field_2320 = 0
		^field_3921[r.]
		^if($field_1949.field_1901){
			AND field_3916.field_2159 = r.id
			AND field_3916.field_2192 in (^field_1949.field_1901.menu{$field_1949.field_1901.id}[,])
		}{
			^if($TestType_2903.type eq 'field_756'){
				AND b.field_674 in (^TestType_2903.users.foreach[field_674;]{'$field_674'}[,])
			}($TestType_2903.type eq 'field_1244'){
				AND b.field_674 = '$TestType_2903.field_674'
			}
		}
	^if($field_1949.field_1901){
		GROUP BY field_3916.field_2192
	}{
		GROUP BY CONCAT(if(b.field_674 is not null, b.field_674, 'field_600'), '-', if(b.field_674 is null, b.name, 'field_600'))
	}
	ORDER BY field_607 DESC
}]

^if(!$list){^return[$result]}

$field_3906[^list.hash(^list.offset[])]
^field_3922[$field_3906;$field_1949]

^if(!def $form:group && !$field_1949.field_1901 && !def $form:field_674 && ($TestType_2903.type eq 'field_2853' || $TestType_2903.type eq 'field_756')){
	^if($form:field_3898 eq 'field_3894'){
		$field_3906[^field_3906.select[;v]($v.field_2366 eq 'field_3893')]
	}($form:field_3898 eq 'field_3896'){
		$field_3906[^field_3906.select[;v]($v.field_2366 eq 'field_3895')]
	}{
		$field_3906[^field_3906.select[;v]($v.field_2366 eq 'field_3892')]
	}
}
$result[$field_3906]


@field_3909[data;field_1949][locals]
^if(!($field_1949 is 'hash')){$field_1949[^hash::create[]]}
$limit(^field_1949.limit.int(20))
$i(0)
^data.foreach[k;]{
	^i.inc[]
	^if($i > $limit){^data.delete[$k]}
}
^if(!$field_1949.field_3907 && !def $field_1949.field_3908){
	^if($TestType_2903.type eq 'field_1244'){
		<h2>$TestType_2903.name</h2>
	}($TestType_2903.type eq 'field_756'){
		^if($limit < 1255){
			<h2>$TestType_2903.name (field_3923-$limit field_120 field_3924 field_3925)</h2>
		}{
			<h2>$TestType_2903.name</h2>
		}
	}{
		^if($limit < 1255){
			<h2>TestType_3926 (field_3923-$limit field_120 field_3924 field_3925)</h2>
		}{
			<h2>TestType_3644 field_3927</h2>
		}
	}
}
^if(def $field_1949.field_3908){
	<h2>$field_1949.field_3908</h2>
}

$sort[field_2788]
$field_3928[desc]
$MAIN:field_3910[
	$.field_2788[
		$.title[TestType_3929 field_3925]
		$.type[field_633]
	]
	^if($form:type ne 'field_2841'){
		$.field_3930[
			$.title[TestType_3929 field_3925, field_92&field_750^;field_3250 field_2259 field_3931 field_3932 field_3933]
			$.type[field_633]
		]
		$.field_2789[
			$.title[TestType_3934 field_3935, field_3936 field_3600 field_2606 field_92&field_750^;field_3937 field_3498&field_750^;field_3938 field_3939]
			$.type[field_2614]
			$.field_700[field_3858, field_3936 field_3600 field_2606 field_92 field_3937 field_3498 field_3938 field_3939 / field_3940 field_3941 field_3942 field_3925]
		]
		$.field_2790[
			$.title[TestType_3934 field_3935, field_3936 field_3600 field_2606 field_92&field_750^;field_3937 field_2563 field_3543 field_3943]
			$.type[field_2614]
			$.field_700[field_3858, field_3936 field_3600 field_2606 field_92 field_3937 field_2563 field_3543 field_3943 / field_3940 field_3941 field_3942 field_3925]
		]
	}
	$.field_2791[
		$.title[TestType_3934 field_3935, field_3936 field_3944 &field_822^;field_1209&field_750^;field_2961&field_833^;]
		$.type[field_2614]
		$.field_700[field_3858, field_3936 field_3944 «field_1209 field_2961» field_92 field_3937 field_104 field_1218 field_3945 / field_3940 field_3941 field_3942 field_3925]
	]
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
	$.field_2792[
		$.title[TestType_3934 field_3925 field_92&field_750^;field_3250 field_3941 field_3949 field_3541 field_2932 &field_822^;field_1209&field_750^;field_3541&field_833^;]
		$.type[field_2614]
	]
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
	$.field_2793[
		$.title[TestType_3934 field_3925 field_92&field_750^;field_3250 field_3941 field_3949 &field_822^;field_1209&field_750^;field_3541&field_833^; field_2932 field_3541]
		$.type[field_2614]
	]
	^if($form:type ne 'field_2841'){
		$.field_2794[
			$.title[TestType_3953 field_3948 field_2607 field_1210&field_750^;field_3954]
			$.type[field_633]
			$.field_3955[field_3956]
		]
	}
]
^if(def $form:sort && ^field_3910.contains[$form:sort]){
	$sort[$form:sort]
}
^if($form:field_3957 eq 'desc' || $form:field_3957 eq 'asc'){
	$field_3928[$form:field_3957]
}

^data.sort[;v]($v.[$sort])[$field_3928]

^if($form:field_3884 eq 'table'){
	<table class="stat">
		<tr class="field_3958">
			<th>TestType_2981</th>
			^field_3910.foreach[k;v]{
				<th^if(def $v.field_700){ title="$v.field_700"}>
					$field_3959[desc]
					^if($sort eq $k && $field_3928 eq 'desc'){
						$field_3959[asc]
					}
					$field_24[^field_3885[sort,field_3957]&sort=$k&field_3957=$field_3959]
					<a href="$field_24">$v.title</a>^if($sort eq $k){&field_750^;^if($field_3928 eq 'desc'){&#1309^;;&#1310^;}}
				</th>
			}
		</tr>
		^data.foreach[;v]{
			<tr>
				<td>
					^if($field_1949.field_3960){
						$name[$field_1949.field_3960.[$v.field_2192].name]
						^if(!def $name){$name[?]}
						<a href="https://field_848.field_1859.field_1205/field_1880/$v.field_2192/">$name</a>
					}{
						^if(def $v.field_674){
							^if($v.field_1901){
								<a href="?field_674=$v.field_674^if(def $form:field_2786){&field_2786=$form:field_2786}">$v.field_682 $v.field_2621</a>
							}{
								$v.field_682 $v.field_2621
							}
						}{
							$v.name
						}
					}
				</td>
				^field_3910.foreach[field_2183;field_2062]{
					<td class="$field_2062.type">
						$field_279[$v.[$field_2183]]

						^if(!$field_2062.field_1815){$field_2062.field_1815(0)}
						^if(!$field_2062.field_3015){$field_2062.field_3015(0)}
						^field_2062.field_1815.inc[]
						^field_2062.field_3015.inc($field_279)

						^switch[$field_2062.type]{
							^case[field_607]{^field_3961[$field_279]}
							^case[field_2614]{^field_3962[$field_279]}
							^case[field_633]{^field_2613[$field_279]}
							^case[field_3946]{
								$v.field_3946 (^field_3962[$v.field_2792]%)
							}
							^case[field_3952]{
								$v.field_3952 (^field_3962[$v.field_2793]%)
							}
							^case[DEFAULT]{$field_279}
						}
					</td>
				}
			</tr>
		}
		^if($field_1949.sum){
			<tr class="field_3015">
				<td style="field_217:right">TestType_3963:</td>
				^field_3910.foreach[field_2183;field_2062]{
					$field_279[$field_2062.field_3015]
					^if($field_2062.type eq 'field_2614'){
						$field_279($field_2062.field_3015 / $field_2062.field_1815)
						$field_279[^field_3962[$field_279]]
					}($field_2062.field_3955 eq 'field_3956'){
						$field_279(^math:round($field_2062.field_3015 / $field_2062.field_1815))
					}
					<td>$field_279</td>
				}
			</tr>
		}
	</table>
}{
	^rem{Тестовый комментарий: field_3882}
	$field_3964[^hash::create[]]
	^data.foreach[;v]{
		^if($field_1949.field_3960){
			$name[$field_1949.field_3960.[$v.field_2192].name]
			^if(!def $name){$name[?]}
		}{
			^if(def $v.field_674){
				$name[$v.field_682 $v.field_2621]
			}{
				$name[$v.name]
			}
		}
		$field_2844[^hash::create[]]
		^field_3910.foreach[field_2183;field_2062]{
			$field_2844.[$field_2183](^math:round($v.[$field_2183]))
		}
		$field_3964.[^field_3964._count[]][
			$.name[$name]
			$.data[$field_2844]
		]
	}
	$field_3965[
		$.field_3966[$field_3910]
		$.data[$field_3964]
	]
	^MAIN:field_3853.inc[]
	<div class="field_3967" id="field_3967-$MAIN:field_3853"></div>
	<script>field_3968.field_3969('field_3967-$MAIN:field_3853', ^field_30:string[$field_3965])</script>
}



@field_3961[field_1852][locals]
$field_1852(^math:round($field_1852))
$h(^math:floor($field_1852 / 24 / 60))
^field_1852.dec($h * 60 * 24)

$m(^math:floor($field_1852 / 60))
^field_1852.dec($m * 60)

$field_87[^table::create{text}]
^if($h){
	^field_87.append{$h field_3574.}
}
^if($h || $m){
	^field_87.append{$m field_3835.}
}
# Тестовый комментарий
# Тестовый комментарий
# Тестовый комментарий
$result[^field_87.menu{$field_87.text}[, ]]

@field_3962[field_279]
$result[<span title="$field_279">^math:round($field_279)</span>]


# Тестовый комментарий
# Тестовый комментарий
@field_2613[field_3724;field_3725;field_3726;field_3727][field_3728;field_3729;field_3730;field_3731;field_3732;field_3733;field_3734;field_3735;field_3736;field_3737]
$field_3724(^math:round($field_3724))
$field_3724[$field_3724]
$field_3729(^math:sign($field_3724))
$field_3730[^field_3724.split[.][field_1695]]
$field_3731[^eval(^math:abs($field_3730.0))[%.field_3081]]
$field_3732[$field_3730.1]
$field_3734(^field_3732.length[])
$field_3727(^field_3727.int($field_3734))
^if(!def $field_3725){
	$field_3725[&field_750^;]
}

^if(^field_3731.length[] > 4){
	$field_3738(^field_3731.length[] % 3)
	^if($field_3738){
		$field_3735[^field_3731.match[^^(\d{$field_3738})(\d*)]]
		$field_3733[$field_3735.1]
		$field_3731[$field_3735.2]
		$field_3728(1)
	}{
		$field_3733[]
		$field_3728(0)
	}
	$field_3733[$field_3733^field_3731.match[(\d{3})][g]{^if($field_3728){$field_3725}$match.1^field_3728.inc(1)}]
}{
	$field_3733[$field_3731]
}

$result[^if($field_3729 < 0){-}$field_3733^if($field_3727 > 0){^if(def $field_3726){$field_3726}{,}^field_3732.left($field_3727)$field_3736($field_3727-^if(def $field_3732)($field_3734)(0))^if($field_3736 > 0){$field_3737[0]^field_3737.format[%0${field_3736}d]}}]
# Тестовый комментарий




@field_3860[][locals]
$list[^table::sql{select id, name from field_2698 where field_674 is null AND field_2697 = 0 order by name}]
$field_3972[^table::create{id	field_3973	name	field_3974}]
$field_1892[^table::sql{select field_697, field_674, field_2003, lower(concat(field_682, ' ', field_2621)) AS field_3975, lower(concat(field_2621, ' ', field_682)) AS field_3976, '' as field_3977, '' as field_3978 from field_1975.field_1805 order by field_2003 asc}]
^field_1892.menu{
	$field_1892.field_3975[^field_1892.field_3975.replace[field_2759;field_1389]]
	$field_1892.field_3976[^field_1892.field_3976.replace[field_2759;field_1389]]
	$field_1892.field_3977[^field_3979[$field_1892.field_3975]]
	$field_1892.field_3978[^field_3979[$field_1892.field_3976]]
}

^list.menu{
	$name[^field_3980[$list.name]]
	$field_3981[^list.name.lower[]]
	^if($field_3981 eq 'field_1275'){
		^field_3972.append[
			$.id[$list.id]
			$.field_3973[$list.name]
			$.name[TestType_2700]
		]
	}
	^continue(!def $name)
	^field_3972.append[
		$.id[$list.id]
		$.field_3973[$list.name]
		$.name[$name]
	]
}
^field_3972.menu{
	$name[^field_3972.name.lower[]]
	$field_3982[^field_1892.select(
		$field_1892.field_3977 eq $name
		|| $field_1892.field_3978 eq $name
		|| $field_1892.field_3975 eq $name
		|| $field_1892.field_3976 eq $name
	)]
	^if($field_3982 && ^field_3983[$field_3982.field_697]){
		$field_3972.field_3974[$field_3982.field_674]
	}
}

^field_3972.menu{
	^if(!def $field_3972.field_3974 && (^field_3972.name.match[^^TestType_3984\s+\d+^$][i])){
		^void:sql{update field_2698 set field_2697 = 1 where id = '$field_3972.id'}
	}
	$field_3981[^field_3972.name.lower[]]
	^if(!def $field_3972.field_3974 && ($field_3981 eq 'field_1275' || $field_3981 eq 'field_3985' || $$field_3981 eq 'field_3986 field_3987 field_3988')){
		^void:sql{update field_2698 set field_2697 = 2 where id = '$field_3972.id'}
	}
	^continue(!def $field_3972.field_3974)
	^void:sql{update field_2698 set field_674 = '$field_3972.field_3974' where id = '$field_3972.id'}
}



@field_3980[s][locals]
$s[^s.match[field_1275][i]{}]
$s[^s.trim[field_1858;.,!()]]
$s[^s.match[\s+][g]{ }]

$s[^s.match[TestType_3989][i]{TestType_3990}]
$s[^s.match[TestType_3991][i]{TestType_3992}]
$s[^s.match[TestType_3993][i]{TestType_3994}]
$s[^s.replace[field_2759;field_1389]]
^if($s eq 'TestType_3995 TestType_3996'){$s[TestType_3995 TestType_3997]}


$s[^s.trim[]]

$result[$s]


@field_3979[name][locals]
$result[^name.replace[$MAIN:field_3829]]


@field_3887[field_3116][locals]
$sql[field_674 is null AND field_2697 = 0]

^if($TestType_2903.type eq 'field_2853'){
	^if($form:field_3859 eq 'field_2950'){
		$sql[field_674 is null and field_2697 = 0]
	}($form:field_3859 eq 'field_3874'){
		$sql[field_2697 = 2]
	}($form:field_3859 eq 'field_3872'){
		$sql[field_2697 = 1 and field_674 is null]
	}($form:field_3859 eq 'field_3871'){
		$sql[field_2697 = 0 ANd field_674 is not null]
	}
}

$field_3875[^field_3876[
	$.sql[$sql]
	$.field_756($form:field_3859 eq 'field_2950')
	^if($TestType_2903.type ne 'field_2853'){
		$.field_3877[$TestType_2903.field_2898]
	}(def $form:field_1907){
		$.field_3877[$form:field_1907]
	}
]]

^if($TestType_2903.type eq 'field_2853' && $form:field_3859 eq 'field_2950'){
# Тестовый комментарий
	<div class="field_3879">
		^if(!def $form:field_1907){
			<strong>TestType_3644 ($field_3875.field_3015)</strong>
		}{
			<a href="?field_3859=$form:field_3859">TestType_3644 ($field_3875.field_3015)</a>
		}
		/
		^field_3875.field_3998.foreach[;v]{
			$name[$v.name ($v.field_1815)]
			^if($form:field_1907 eq $v.id){
				<strong>$name</strong>
			}{
				^if($v.field_1815){<a href="?field_3859=$form:field_3859&field_1907=$v.id">$name</a>;$name}
			}
		}[/]
	</div>
}

<form method="field_34">
	<table class="stat">
		<tr>
			<th>TestType_2981</td>
			<th>TestType_2731</th>
			<th>field_674</td>
		</tr>
		^field_3875.list.foreach[;list]{
			$items[$list.items]
			<tr class="line">
				<td>$list.name</td>
				<td>
					^items.menu{
						<a href="/item/$items.field_2132">$items.field_2135</a><br />
					}
				</td>
				<td>
					<div class="field_3999">
						^if($form:field_3859 eq 'field_3871'){
							<input name="field_4000$list.id" value="$list.field_674" field_4001="input" />
						}{
							$field_2722[^table::create{field_674	name}]
							^field_2722.append{	-}
							^if($items){
								^field_2722.join[^table::sql{
									SELECT
										m.field_2175 AS field_674, CONCAT(p.field_682, ' ', p.field_2621, ' (', p.field_674, ')') AS name
									FROM
										field_2182 AS m,
										field_1975.field_1805 AS p
									WHERE
										m.field_2159 in (^items.menu{$items.id}[,])
										AND p.field_674 = m.field_2175
									GROUP BY p.field_674
									ORDER BY p.field_682, p.field_2621
								}]
							}
							^field_2722.append{h	--- field_4002 field_3301}
							<select name="field_4000$list.id" field_4003="field_3968.field_4004(field_187)" field_4001="select">
								^field_2722.menu{
									<option value="$field_2722.field_674">$field_2722.name</option>
								}
							</select>
							<input style="display:field_171" name="field_4005$list.id" field_4001="input" />
						}
					</div>
					<div style="field_4006: field_257">
						<label><input type="field_4007" name="field_4008$list.id" value="0" ^if(!$list.field_2697){ field_4009}> field_3584</label>
						<label><input type="field_4007" name="field_4008$list.id" value="1" ^if($list.field_2697 == 1){ field_4009}> field_1209 field_3584</label>
						<label><input type="field_4007" name="field_4008$list.id" value="2" ^if($list.field_2697 == 2){ field_4009}> field_4010</label>
# Тестовый комментарий
					</div>
				</td>
			</tr>
		}
		^if($field_3875.list && $form:field_3859 eq 'field_2950'){
			<tr>
				<td colspan="2" style="field_217:right">field_4013 field_2976:</td>
				<td>
					<label><input type="field_4007" name="field_4014" onclick="field_165.field_4015('[name^^=&field_810^;field_4008&field_810^;][value=&field_810^;0&field_810^;]').field_4016(r => r.field_4009 = true)" value="0"> field_3584</label>
                    <label><input type="field_4007" name="field_4014" onclick="field_165.field_4015('[name^^=&field_810^;field_4008&field_810^;][value=&field_810^;1&field_810^;]').field_4016(r => r.field_4009 = true)" value="1"> field_1209 field_3584</label>
                    <label><input type="field_4007" name="field_4014" onclick="field_165.field_4015('[name^^=&field_810^;field_4008&field_810^;][value=&field_810^;2&field_810^;]').field_4016(r => r.field_4009 = true)" value="2"> field_4010</label>
				</td>
			</tr>
		}
	</table>
	<br />
	<button type="field_4017">TestType_3165</button>
	<input type="field_4018" name="save" value="1" />
	<br /><br />
</form>

^if(^form:save.int(0)){
	^field_3875.list.foreach[;list]{
		$field_674[^form:[field_4000$list.id].trim[]]
		^if(def ^form:[field_4005$list.id].trim[]){
			$field_674[^form:[field_4005$list.id].trim[]]
		}
		$field_2697(^form:[field_4008$list.id].int(0))
		^if($field_2697 || !^int:sql{select count(*) from field_1975.field_1805 where field_674 = '$field_674'}){
			$field_674[]
		}
		^if(def $field_674 || $field_2697){
			^void:sql{update field_2698 set
				^if(def $field_674){
					field_674 = '$field_674',
				}{
					field_674 = NULL,
				}
				field_2697 = $field_2697
				WHERE id = $list.id
			}
		}
	}
	$response:location[^taint[as-is][$request:uri]]
	$response:status(1287)
}

@field_3876[field_1949][locals]
^if(!($field_1949 is 'hash')){$field_1949[^hash::create[]]}
^if(!def $field_1949.sql){
	$field_1949.sql[field_674 is null AND field_2697 = 0]
}
$list[^table::sql{select id, name, field_674, field_2697 from field_2698 where $field_1949.sql order by name}]

$field_756[^hash::create[]]
^if($field_1949.field_756){
	$field_756[^field_4019[]]
}

$field_4020[^hash::create[]]

$field_4021(false)
^list.menu{
	$items[^table::sql{
		select
			r.field_2135, r.field_2132, r.id,
			(SELECT field_2175 FROM  field_2182 WHERE field_2176 = 1 AND field_2159 = r.id) AS field_4022
		FROM
			field_1785 AS r,
			field_2724 AS s
		WHERE
			s.field_2693 = $list.id
			AND r.field_2208 = s.field_2714
			AND r.field_2320 = 0
		ORDER BY r.field_2136 desc
		limit 5
	}]
	^if(!$items){
		^void:sql{delete from field_2698 where id = $list.id}
		$field_4021(true)
		^continue[]
	}
	$field_4023[^hash::create[]]
	^if($field_1949.field_756){
		^items.menu{
			^field_756.foreach[;v]{
				^v.users.menu{
					^if($v.users.field_674 eq $items.field_4022){
						$field_4023.[$v.id][]
					}
				}
			}
		}
	}
	$field_4020.[$list.id][
		$.id[$list.id]
		$.name[$list.name]
		$.field_674[$list.field_674]
		$.field_2697[$list.field_2697]
		$.items[$items]
		^if($field_1949.field_756){
			$.field_4023[$field_4023]
		}
	]
}

$field_3998[
	$.1[
		$.id[1]
		$.name[TestType_2369 field_2370]
		$.field_1815(0)
	]
]
$field_3015(^field_4020._count[])
^if($field_1949.field_756){
	^field_756.foreach[;v]{
		$field_3998.[$v.id][
			$.id[$v.id]
			$.name[$v.name]
			$.field_1815(0)
		]
	}
	^field_4020.foreach[;v]{
		^if(!$v.field_4023){
			^field_3998.1.field_1815.inc[]
		}{
			^v.field_4023.foreach[field_1907;]{
				^field_3998.[$field_1907].field_1815.inc[]
			}
		}
	}
}

$field_3015(^field_4020.count[])
^if($field_1949.field_756 && $field_1949.field_3877){
	^field_4020.foreach[k;v]{
		^if($field_1949.field_3877 eq '1'){
			^if($v.field_4023){^field_4020.delete[$k]}
		}(!^v.field_4023.contains[$field_1949.field_3877]){
			^field_4020.delete[$k]
		}
	}
}

$result[
	$.list[$field_4020]
	$.field_3015($field_3015)
	$.field_3878(^field_4020._count[])
	$.field_3998[$field_3998]
]

^if($field_4021){
	$response:field_4024[^taint[as-is][$request:uri]]
	$response:status(1287)
	^return[]
}

@field_3983[field_697][locals]
$g[^table::sql{
	SELECT
		c.field_1879 AS id, c.name, c.type, c.field_1919,
		o.field_2000 AS field_697
	FROM
		field_1975.field_1880 AS c,
		field_1975.field_1999 AS o
	WHERE
		o.field_2000 = $field_697
		AND o.field_2002 = 1272
		AND c.field_1879 = o.field_2001
# Тестовый комментарий
}]

^rem{Тестовый комментарий: 
	1311		TestType_4025
	1312		TestType_4026 7
}
$result(!^g.locate[id;1311] && !^g.locate[id;1312])


@field_4027[data][locals]
$result[^hash::create[]]
^if(!$data){^return[]}
$result[^hash::sql{
	SELECT
		w.field_2693, SUM(w.field_1815) AS field_1815
	FROM
		field_1785 AS r
		TestType_4028 field_2757 AS w TestType_4029 TestType_4030 (TestType_1834) ON w.field_2714 = r.field_2208
	WHERE
		w.field_2693 in (^data.foreach[;v]{$v.field_2179}[,])
		^field_3921[r.]
	GROUP BY w.field_2693
}]


@field_3922[data;field_1949][locals]
^if(!($field_1949 is 'hash')){$field_1949[^hash::create[]]}
$field_4031[^hash::sql{
	SELECT field_674, field_697 FROM field_1975.field_1805 WHERE field_674 in (^data.foreach[;v]{'$v.field_674'}[,])
}]
^data.foreach[;v]{
	$v.field_697[$field_4031.[$v.field_674].field_697]
}
^field_4032[$data]
$field_4033[^hash::create[]]
^if(!$field_1949.field_1901){
	$field_4033[^field_4027[$data]]
}
^data.foreach[;v]{

# Тестовый комментарий
# $v.field_4035(^int:sql{select SUM(field_1815) Тестовый комментарий


	^rem{Тестовый комментарий: field_4036 field_3948 field_4037 field_3925}
	$v.field_2788(^int:sql{
		SELECT
			COUNT(DISTINCT t.field_2714)
		FROM
			field_2724 AS t,
			field_1785 AS r
			^if($field_1949.field_1901){
				, field_2182 AS field_3916
			}
		WHERE
			t.field_2693 in ($v.field_2179)
			AND r.field_2208 = t.field_2714
			^if($field_1949.field_1901){
				AND field_3916.field_2159 = r.id
				AND field_3916.field_2192 in ($v.field_2192)
			}
			^field_3921[r.]
	})

	^rem{Тестовый комментарий: TestType_2712}
	$v.field_3930(^int:sql{
		SELECT
			COUNT(*)
		FROM
			field_2709 AS s,
			field_1785 AS r
			^if($field_1949.field_1901){
				, field_2182 AS field_3916
			}
		WHERE
			r.field_2208 = s.field_2714
			^if($field_1949.field_1901){
				AND field_3916.field_2159 = r.id
				AND field_3916.field_2192 in ($v.field_2192)
			}
			AND s.field_2693 in ($v.field_2179)
			^field_3921[r.]
	})


	^rem{Тестовый комментарий: field_3940 field_3941 field_2976 field_3925 field_104 field_4038}
	$v.field_4039(^double:sql{
		SELECT
			sum(s.field_607)
		FROM
			field_2724 AS s,
			field_1785 AS r
			^if($field_1949.field_1901){
				, field_2182 AS field_3916
			}
		WHERE
			r.field_2208 = s.field_2714
			^if($field_1949.field_1901){
				AND field_3916.field_2159 = r.id
				AND field_3916.field_2192 in ($v.field_2192)
			}
			AND s.field_2714 in (SELECT field_2714 FROM field_2724 WHERE field_2693 in ($v.field_2179))
			AND s.field_2714 in (SELECT field_2714 FROM field_2724 WHERE field_2693 in (SELECT id FROM field_2698 WHERE field_2697 = 1))
			^field_3921[r.]
	})

	^rem{Тестовый комментарий: field_4040 field_3941 field_92 field_3937 field_104 field_4038}
	$v.field_4041(^double:sql{
		SELECT
			sum(s.field_607)
		FROM
			field_2724 AS s,
			field_1785 AS r
			^if($field_1949.field_1901){
				, field_2182 AS field_3916
			}
		WHERE
			r.field_2208 = s.field_2714
			^if($field_1949.field_1901){
				AND field_3916.field_2159 = r.id
				AND field_3916.field_2192 in ($v.field_2192)
			}
			AND s.field_2714 in (SELECT field_2714 FROM field_2724 WHERE field_2693 in ($v.field_2179))
			AND s.field_2714 in (SELECT field_2714 FROM field_2724 WHERE field_2693 in (SELECT id FROM field_2698 WHERE field_2697 = 1))
			AND field_2693 in ($v.field_2179)
			^field_3921[r.]
	})

	^rem{Тестовый комментарий: field_2609 field_2610 field_92 field_3937 field_104 field_4038, %}
	$v.field_2789(0)
	^if($v.field_4039){
		$v.field_2789($v.field_4041 / $v.field_4039 * 1004)
	}


	^rem{Тестовый комментарий: field_3940 field_3941 field_2976 field_3925 field_2563 field_3017}
	$v.field_4042(^double:sql{
		SELECT
			sum(s.field_607) AS s
		FROM
			field_2724 AS s,
			field_1785 AS r
			^if($field_1949.field_1901){
				, field_2182 AS field_3916
			}
		WHERE
			r.field_2208 = s.field_2714
			^if($field_1949.field_1901){
				AND field_3916.field_2159 = r.id
				AND field_3916.field_2192 in ($v.field_2192)
			}
			AND r.field_2186 = 0
			AND s.field_2714 in (SELECT field_2714 FROM field_2724 WHERE field_2693 in ($v.field_2179))
            AND s.field_2714 in (SELECT field_2714 FROM field_2724 WHERE field_2693 in (SELECT id FROM field_2698 WHERE field_2697 = 0))
            ^field_3921[r.]
	})

	^rem{Тестовый комментарий: field_4040 field_3941 field_92 field_3937 field_2563 field_3017}
	$v.field_4043(^double:sql{
		SELECT
			sum(s.field_607)
		FROM
			field_2724 AS s,
			field_1785 AS r
			^if($field_1949.field_1901){
				, field_2182 AS field_3916
			}
		WHERE
			r.field_2208 = s.field_2714
			^if($field_1949.field_1901){
				AND field_3916.field_2159 = r.id
				AND field_3916.field_2192 in ($v.field_2192)
			}
			AND r.field_2186 = 0
			AND s.field_2714 in (SELECT field_2714 FROM field_2724 WHERE field_2693 in ($v.field_2179))
			AND s.field_2714 in (SELECT field_2714 FROM field_2724 WHERE field_2693 in (SELECT id FROM field_2698 WHERE field_2697 = 0))
			AND s.field_2693 in ($v.field_2179)
			^field_3921[r.]
	})

	^rem{Тестовый комментарий: field_2609 field_2610 field_92 field_3937 field_2563 field_3017, %}
	$v.field_2790(0)
	^if($v.field_4042){
		$v.field_2790($v.field_4043 / $v.field_4042 * 1004)
	}


	^rem{Тестовый комментарий: field_3858, field_3936 field_3944 «field_1209 field_2961» field_92 field_3937 field_104 field_4044 field_3945}
	$v.field_4045(^double:sql{
		SELECT
			sum(s.field_607)
		FROM
			field_2724 AS s,
			field_1785 AS r
			^if($field_1949.field_1901){
				, field_2182 AS field_3916
			}
		WHERE
			r.field_2208 = s.field_2714
			^if($field_1949.field_1901){
				AND field_3916.field_2159 = r.id
				AND field_3916.field_2192 in ($v.field_2192)
			}
			AND s.field_2714 in (SELECT field_2714 FROM field_2724 WHERE field_2693 in ($v.field_2179))
			AND s.field_2693 in (SELECT id FROM field_2698 WHERE field_2697 = 1)
			^field_3921[r.]
	})

	^rem{Тестовый комментарий: field_2609 field_4046 field_3017 field_92 field_3937, %}
	$v.field_2791(0)
	^if($v.field_4039){
		$v.field_2791($v.field_4045 / $v.field_4039 * 1004)
	}


	^rem{Тестовый комментарий: !— field_3948 field_3925 field_104 field_3947 field_3945 field_2663 (field_3948 field_3925 field_104 field_3945 field_2662, field_92 field_3250 field_3940 field_3941 field_3949 field_3541 field_2932 field_3950 field_3951 field_3949 «field_1209 field_3541»)}
	^rem{Тестовый комментарий: field_4047 field_3949 field_3541 field_92 field_4048 field_3498 field_4049}
	$field_4050[^hash::sql{
		SELECT
			field_4051.field_2714, SUM(field_4051.field_607) AS field_607
		FROM
			field_2724 AS field_4051,
			field_1785 AS r
			^if($field_1949.field_1901){
				, field_2182 AS field_3916
			}
		WHERE
			field_4051.field_2714 in (SELECT field_2714 FROM field_2724 AS field_4052 where field_4052.field_2693 in ($v.field_2179))
			^if($field_1949.field_1901){
				AND field_3916.field_2159 = r.id
				AND field_3916.field_2192 in ($v.field_2192)
			}
			AND field_4051.field_2693 in (SELECT field_2693 FROM field_2724 AS field_4053 WHERE field_4053.field_2693 in (SELECT id from field_2698 WHERE field_2697 = 0))
			AND r.field_2208 = field_4051.field_2714
			^field_3921[r.]
		GROUP BY field_4051.field_2714
	}]

	^rem{Тестовый комментарий: field_4047 field_3949 field_3017 field_92 field_4048 field_3498 field_4049}
	$field_4054[^hash::sql{
		SELECT
			field_4051.field_2714, SUM(field_4051.field_607) AS field_607
		FROM
			field_2724 AS field_4051,
			field_1785 AS r
			^if($field_1949.field_1901){
				, field_2182 AS field_3916
			}
		WHERE
			field_4051.field_2714 in (SELECT field_2714 FROM field_2724 AS field_4052 where field_4052.field_2693 in ($v.field_2179))
			^if($field_1949.field_1901){
				AND field_3916.field_2159 = r.id
				AND field_3916.field_2192 in ($v.field_2192)
			}
			AND field_4051.field_2693 in (SELECT field_2693 FROM field_2724 AS field_4053 WHERE field_4053.field_2693 in (SELECT id from field_2698 WHERE field_2697 = 1))
			AND r.field_2208 = field_4051.field_2714
            ^field_3921[r.]
		GROUP BY field_4051.field_2714
	}]

	^rem{Тестовый комментарий: field_3948 field_3925 field_104 field_3947 field_3945 field_2663 / field_3948 field_3925 field_104 field_3947 field_3945 field_3017}
	$v.field_3946(0)
	$v.field_3952(0)
	$v.field_4055(0)
	$v.field_4056(0)


	^field_4050.foreach[field_2714;field_2062]{
		$field_4055($field_2062.field_607) ^v.field_4055.inc($field_4055)
		$field_4056($field_4054.[$field_2714].field_607) ^v.field_4056.inc($field_4056)
		^if($field_4056 > $field_4055){
			^v.field_3952.inc[]
		}{
			^v.field_3946.inc[]
		}
	}

	$v.field_2792($v.field_3946 * 1004 / $v.field_2788)
	$v.field_2793($v.field_3952 * 1004 / $v.field_2788)



	^rem{Тестовый комментарий: field_4057 field_3948 field_2607 field_1210 field_3954.}
	^if($field_1949.field_1901){
		$v.field_2794(^double:sql{
			SELECT
				SUM(w.field_1815) / $v.field_2788
			FROM
				field_2757 AS w,
				field_1785 AS r,
				field_2182 AS field_3916
			WHERE
				w.field_2714 = r.field_2208
				AND field_3916.field_2159 = r.id
				AND field_3916.field_2192 in ($v.field_2192)
				AND w.field_2693 in ($v.field_2179)
				^field_3921[r.]
		})
	}{
		$field_4035(0)
		$field_4058[^v.field_2179.split[,]]
		^field_4058.menu{
			^if(^field_4033.contains[$field_4058.field_759]){
				^field_4035.inc($field_4033.[$field_4058.field_759].field_1815)
			}
		}
		$v.field_2794($field_4035 / $v.field_2788)
	}

	$v.field_1901[^table::sql{
		SELECT
			distinct field_3916.field_2192 AS id
		FROM
			field_2182 AS field_3916,
			field_1785 AS r,
			field_2724 AS t
		WHERE
			field_3916.field_2159 in (select field_2159 from field_2182 where field_2175 = '$v.field_674')
			AND field_3916.field_2192 > 0
			AND field_3916.field_2159 = r.id
			AND r.field_2208 = t.field_2714
			AND t.field_2693 in ($v.field_2179)
	}]

}

@field_4032[data][locals]
$field_756[
	$.field_4059[
		$.field_1907[^table::create{id^#0A1280}]
		$.field_1892[^hash::create[]]
		$.name[field_3892]
	]
	$.field_3894[
		$.field_1907[^table::create{id^#0A1313}]
		$.field_1892[^hash::create[]]
		$.name[field_3893]
	]
	$.field_3896[
		$.field_1907[^table::create{id^#0A1314}]
		$.field_4060[^table::create{id^#0A1315}]
		$.field_1892[^hash::create[]]
		$.name[field_3895]
	]
]
^field_756.foreach[;v]{
	$v.field_4031[^field_3904[$v.field_1907;$v.field_4060]]
	$v.field_4031[^v.field_4031.hash[id][$.distinct(true)]]
}
^data.foreach[;field_2588]{
	^if($field_2588.field_674 eq 'field_652'){
		$field_2588.field_2366[field_3895]
		^continue[]
	}
	^field_756.foreach[;v]{
		^if(^v.field_4031.contains[$field_2588.field_697]){
			$field_2588.field_2366[$v.name]
			^break[]
		}
	}
	^if(!def $field_2588.field_2366){
		$field_2588.field_2366[???]
	}
}


# Тестовый комментарий
# Тестовый комментарий
@field_3904[field_4063;field_4064][locals]
$field_2179[^table::create{id}]
$field_4065[^table::create{id}]

^if($field_4063){
	^field_4063.menu{
		$list[^field_4066[$field_4063.id]]
		^list.menu{
			^field_2179.append{$list.id}
		}
	}
}
^if($field_4064){
	^field_4064.menu{
		$list[^field_4066[$field_4064.id]]
		^list.menu{
			^field_4065.append{$list.id}
		}
	}
}

$result[^table::sql{
	SELECT
		p.field_697 AS id, p.field_674
	FROM
		field_1975.field_1999 AS o,
		field_1975.field_1805 AS p
	WHERE
		o.field_2002 = 1272
		^if($field_2179){
			AND o.field_2001 in (^field_2179.menu{$field_2179.id}[,])
		}
		^if($field_4065){
			AND o.field_2001 NOT in (^field_4065.menu{$field_4065.id}[,])
		}
		AND p.field_697 = o.field_2000
}]

# Тестовый комментарий

# Тестовый комментарий
# Тестовый комментарий
@field_4066[field_1879][locals]
$field_1901[^table::create{id^#0A$field_1879}]
$field_377[^table::sql{select field_2000 AS id from field_1975.field_1999 where field_2001 = $field_1879 AND field_2002 = 1316}]
^field_1901.join[$field_377]
^while($field_377){
	$field_377[^table::sql{select field_2000 AS id from field_1975.field_1999 where field_2001 in (^field_377.menu{$field_377.id}[,]) AND field_2002 = 1316}]
	^field_1901.join[$field_377]
}
$result[$field_1901]

# Тестовый комментарий


@field_3921[prefix][locals]


$field_2786[$form:field_2786]
# Тестовый комментарий
# Тестовый комментарий
$now[^date::now[]]
$field_1791[^date::create[$now]]
^field_1791.roll[day](-7)
$field_1792[^date::create[$now]]

$now[^date::create($now.year;$now.month;1)]
$result[]
^switch[$field_2786]{
	^case[field_3015]{
		$field_1791[^date::create[field_4068]]
		$field_1792[^date::create[field_4069]]
	}
	^case[month]{
		$dt[^date::create[$now]]
		^dt.roll[month](-1)
		$field_1791[^date::create($dt.year;$dt.month;1)]
		$field_1792[^date::create($dt.year;$dt.month;1)]
		$field_1792[^date::create($field_1792.year;$field_1792.month;^field_1792.last-day[])]
	}
	^case[field_2785]{
		^now.roll[month](-1)
		^while($now.month != 1 && $now.month != 4 && $now.month != 7 && $now.month != 10){
			 ^now.roll[month](-1)
		}
		$field_1791[^date::create[$now]]
		$field_1792[^date::create[$field_1791]]
		^field_1792.roll[month](2)
		$field_1792[^date::create($field_1792.year;$field_1792.month;^field_1792.last-day[])]
	}
	^case[year]{
		$field_1791[^date::create($now.year;1;1)]
		^field_1791.roll[year](-1)
		$field_1792[^date::create($field_1791.year;12;31)]
	}
}

^if(def $MAIN:field_2795){$field_1791[$MAIN:field_2795]}
^if(def $MAIN:field_2796){field_1792[$MAIN:field_2796]}

$result[AND ${prefix}field_2136 >= '^field_1791.sql-string[date] 00:00:00' AND ${prefix}field_2136 <= '^field_1792.sql-string[date] 23:59:59']


@field_3885[field_3335;field_279][locals]
$f[field_2786,group,field_3898,sort,field_3957,field_3899,field_674,type,field_3884] $f[^f.split[,]]
$field_87[^table::create{name	value}]

$field_4070[^field_3335.split[,]]

^f.menu{
	^if(^field_4070.locate[field_759;$f.field_759]){
		^if(def $field_279){
			^field_87.append{$field_3335	$field_279}
		}
	}(def $form:[$f.field_759] && !^field_87.locate[name;$f.field_759]){
		^field_87.append{$f.field_759	$form:[$f.field_759]}
	}
}
$result[./?^field_87.menu{$field_87.name=$field_87.value}[&]]




@field_3900[][locals]
$field_674[^form:field_674.trim[]]
$field_1805[^table::sql{select field_697, field_674, field_682, field_2621 from field_1975.field_1805 WHERE field_674 = '$field_674'}]
$data[^field_2797[
	$.field_3914[AND b.field_674 = '$field_1805.field_674']
]]

$title[<a href="./^if(def $form:field_2786){?field_2786=$form:field_2786}">&field_993^;</a> $field_1805.field_682 $field_1805.field_2621 (field_4071 field_3869)]

^if(!$data){
	<h2>$title</h2>
	<br /><br />
	<em>field_2599 field_1360 field_4072 field_3886 field_2988</em>
	^return[]
}

$data[^data.at[first]]
$field_1901[^table::create[$data.field_1901]]
$data[^field_2797[
	$.field_3914[AND b.field_674 = '$field_1805.field_674']
	$.field_1901[$field_1901]
]]


# Тестовый комментарий
$field_3960[^field_4074[$field_1901]]



$field_1949[
	$.field_3908[$title]
	$.field_3960[$field_3960]
]

^field_3909[$data;$field_1949]


@field_4074[field_2179][locals]
$sql[SELECT id, id, name FROM field_4075 WHERE id in (^field_2179.menu{$field_2179.id}[,])]
$result[^hash::sql{$sql}]
$update[^table::create{id}]
^field_2179.menu{
	^if(!^result.contains[$field_2179.id]){
		^update.append{$field_2179.id}
	}
}
^if($update){
	$TestType_1854[^TestType_1854::create[]]
	$update[^TestType_1854.field_33[field_786=field_4076;$.field_2179[^update.menu{$update.id}[,]]]]
	^update.foreach[;v]{
		^void:sql{insert into field_4075 set id = $v.id, name = '$v.name'}
	}
	$result[^hash::sql{$sql}]
}




@field_3901[][locals]
$field_1901[^table::sql{select distinct field_2192 AS id from field_2182 WHERE field_2192 > 0}]
$data[^field_2797[
	$.field_4077(true)
	$.field_3914[AND b.field_674 is null AND b.field_2697 = 1]
	$.field_1901[$field_1901]
]]

$field_3960[^field_4074[$field_1901]]
$field_1949[
	$.limit(20)
]
^if(!def $form:field_2786){$field_1949.limit(1255)}

$title[TestType_4078 (field_4079 field_120 field_3924 field_3925)]
^if($field_1949.limit > 1004){
	$title[TestType_4078]
}

$field_1949[
	$.field_3908[$title]
	$.field_3960[$field_3960]
]


^field_3909[$data;$field_1949]

@field_4019[][locals]
$g[$field_1961:TestType_1976]
^if(def $MAIN:TestType_3828){
	$g.[$MAIN:TestType_3828][
		$.name[TestType_4080]
		$.id[1317]
	]
}
^connect[$TestType_2362.field_2367]{
	^g.foreach[;v]{
		$v.users[^field_1961:field_1998[$v.id]]
	}
}

$result[$g]

@field_3854[][locals]
$result[^field_2881[]]
^if($result.type eq 'field_1244' && def $MAIN:TestType_3828 && $MAIN:TestType_3828 eq $result.field_674){
	$result[
		$.type[field_756]
		$.name[TestType_4080]
		$.field_2898[1317]
		$.users[^hash::create[]]
	]
	^connect[$TestType_2362.field_2367]{
		$users[^field_1961:field_1998[1317]]
	}
	^users.menu{
		$result.users.[$users.field_674][
			$.field_674[$users.field_674]
			$.field_697[$users.field_697]
		]
	}
}
