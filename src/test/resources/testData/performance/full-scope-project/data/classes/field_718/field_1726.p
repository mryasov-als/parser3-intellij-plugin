@CLASS
field_1726

@BASE
field_1543

@field_1557[]
^BASE:field_1557[]
^if($self.field_28.field_1727){
	^rem{Тестовый комментарий: * TestType_1728 field_1729 field_1730 field_1731 field_1732 *}
	^self.replace[([field_1733])\s+(?=[.,!\?:^;])][field_119]{$match.1}
	^rem{Тестовый комментарий: * TestType_1734 field_1729 field_1735 field_1736 field_1732 *}
	^self.replace[(?<=[field_1737])([,:^;]|[.\?!]{1,3})(?=[field_1737])][field_119]{$match.1 }
	^self.replace[(?<!\d)([,:])\b(?!\d|[field_733])][g]{$match.1 }
}
# Тестовый комментарий

@field_1569[]
^BASE:field_1569[]
^self.replace[&field_747^;^#(\d+)?^;][g]{&^#${match.1}^;}
# Тестовый комментарий
